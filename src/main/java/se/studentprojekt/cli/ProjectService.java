package se.studentprojekt.cli;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.*;
import com.mongodb.client.model.*;
import org.bson.Document;
import org.bson.conversions.Bson;
import redis.clients.jedis.Jedis;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

final class ProjectService implements AutoCloseable {
    private static final ObjectMapper JSON=new ObjectMapper();
    private final MongoClient mongo=MongoClients.create(Settings.MONGO_URI);
    private final MongoDatabase db=mongo.getDatabase(Settings.DB);
    private final MongoCollection<Document> docs=db.getCollection(Settings.DOCS);
    private final MongoCollection<Document> chunks=db.getCollection(Settings.CHUNKS);
    private final Jedis redis;
    private final OllamaEmbeddings ollama=new OllamaEmbeddings();
    ProjectService() {
        redis=Settings.REDIS_PASSWORD.isBlank()?new Jedis(Settings.REDIS_HOST,Settings.REDIS_PORT):new Jedis(Settings.REDIS_HOST,Settings.REDIS_PORT);
        if(!Settings.REDIS_PASSWORD.isBlank())redis.auth(Settings.REDIS_PASSWORD);
        docs.createIndex(Indexes.ascending("sourcePath"),new IndexOptions().unique(true));
        chunks.createIndex(Indexes.ascending("documentId"));
        chunks.createIndex(Indexes.text("text"));
    }
    int importPath(Path input) throws Exception {
        if(!Files.exists(input))throw new IllegalArgumentException("Sökvägen finns inte: "+input);
        List<Path> files;
        if(Files.isRegularFile(input))files=List.of(input);
        else try(var paths=Files.walk(input)){files=paths.filter(Files::isRegularFile).sorted().toList();}
        int imported=0, newChunks=0;
        for(Path file:files) {
            String name=file.getFileName().toString().toLowerCase(Locale.ROOT);
            if(!(name.endsWith(".txt")||name.endsWith(".md"))) { System.out.println("Hoppar över fil med ej stött format: "+file); continue; }
            String content=Files.readString(file,StandardCharsets.UTF_8).trim();
            if(content.isEmpty()){System.out.println("Hoppar över tom fil: "+file);continue;}
            String source=file.toAbsolutePath().normalize().toString(), hash=sha256(content), id=sha256(source);
            Document old=docs.find(Filters.eq("sourcePath",source)).first();
            if(old!=null && hash.equals(old.getString("contentHash"))){System.out.println("Oförändrad, hoppar över: "+file);continue;}
            List<String> pieces=Chunker.split(content,Settings.CHUNK_TOKENS,Settings.CHUNK_OVERLAP_TOKENS);
            List<List<Double>> vectors=ollama.embed(pieces);
            Document metadata=new Document("_id",id).append("sourcePath",source).append("fileName",file.getFileName().toString())
                    .append("contentHash",hash).append("modifiedAt",Instant.now().toString()).append("content",content);
            docs.replaceOne(Filters.eq("_id",id),metadata,new ReplaceOptions().upsert(true));
            chunks.deleteMany(Filters.eq("documentId",id));
            List<Document> rows=new ArrayList<>();
            for(int i=0;i<pieces.size();i++) rows.add(new Document("documentId",id).append("sourcePath",source)
                    .append("fileName",file.getFileName().toString()).append("chunkNumber",i).append("text",pieces.get(i))
                    .append("embedding",vectors.get(i)).append("contentHash",hash));
            if(!rows.isEmpty())chunks.insertMany(rows);
            imported++;newChunks+=rows.size();
            System.out.printf("Importerad %s (%d chunks)%n",file,rows.size());
        }
        clearCaches();
        ensureVectorIndex();
        if(imported>0){ redis.incr(Settings.PREFIX+"stats:imports"); redis.incrBy(Settings.PREFIX+"stats:chunks",newChunks); }
        return imported;
    }
    List<SearchHit> search(String mode,String query) throws Exception {
        String normalized=query.trim().replaceAll("\\s+"," "); if(normalized.isEmpty())throw new IllegalArgumentException("Sökfrågan får inte vara tom.");
        redis.lpush(Settings.PREFIX+"recent:queries",normalized); redis.ltrim(Settings.PREFIX+"recent:queries",0,19);
        redis.incr(Settings.PREFIX+"stats:searches");
        String resultKey=Settings.PREFIX+"result:"+sha256(mode+"|"+Settings.MIN_SIMILARITY+"|"+normalized);
        String cached=redis.get(resultKey);
        if(cached!=null){redis.incr(Settings.PREFIX+"stats:cacheHits");System.out.println("Källa: Redis cache (resultat TTL)");return JSON.readValue(cached,new TypeReference<>(){});}
        redis.incr(Settings.PREFIX+"stats:cacheMisses"); System.out.println("Källa: MongoDB (cache MISS)");
        List<SearchHit> result=switch(mode){case "search"->textSearch(normalized);case "vsearch"->vectorSearch(normalized);default->hybridSearch(normalized);};
        redis.setex(resultKey,Settings.RESULT_TTL,JSON.writeValueAsString(result)); return result;
    }
    private List<SearchHit> textSearch(String q) {
        List<SearchHit> out=new ArrayList<>();
        for(Document d:chunks.find(Filters.text(q)).projection(Projections.metaTextScore("score")).sort(Sorts.metaTextScore("score")).limit(Settings.LIMIT))
            out.add(new SearchHit(d.getString("sourcePath"),d.getString("fileName"),d.getString("text"),d.getDouble("score")));
        return out;
    }
    private List<Double> queryVector(String q) throws Exception {
        String key=Settings.PREFIX+"qvec:"+sha256(Settings.MODEL+"|"+q.toLowerCase(Locale.ROOT)); String cached=redis.get(key);
        if(cached!=null){System.out.println("Frågeembedding: återanvänd från Redis (24 h)");return JSON.readValue(cached,new TypeReference<>(){});}
        List<Double> vector=ollama.embed(List.of(q)).getFirst(); redis.setex(key,Settings.VECTOR_TTL,JSON.writeValueAsString(vector)); return vector;
    }
    private List<SearchHit> vectorSearch(String q) throws Exception {
        List<Double> vector=queryVector(q); Document stage=new Document("index",Settings.VECTOR_INDEX).append("path","embedding")
                .append("queryVector",vector).append("numCandidates",Math.max(50,Settings.LIMIT*10)).append("limit",Settings.LIMIT*4);
        List<SearchHit> out=new ArrayList<>();
        for(Document d:chunks.aggregate(List.of(new Document("$vectorSearch",stage),new Document("$project",new Document("sourcePath",1).append("fileName",1).append("text",1).append("score",new Document("$meta","vectorSearchScore")))))) {
            double score=((Number)d.get("score")).doubleValue(); if(score>=Settings.MIN_SIMILARITY)out.add(new SearchHit(d.getString("sourcePath"),d.getString("fileName"),d.getString("text"),score));
            if(out.size()>=Settings.LIMIT)break;
        }
        return out;
    }
    private List<SearchHit> hybridSearch(String q) throws Exception {
        List<SearchHit> text=textSearch(q), semantic=vectorSearch(q); Map<String,Double> scores=new HashMap<>(); Map<String,SearchHit> hits=new HashMap<>();
        for(int i=0;i<text.size();i++){SearchHit h=text.get(i);String k=h.path()+"#"+h.text();hits.put(k,h);scores.merge(k,1.0/(60+i+1),Double::sum);}
        for(int i=0;i<semantic.size();i++){SearchHit h=semantic.get(i);String k=h.path()+"#"+h.text();hits.put(k,h);scores.merge(k,1.0/(60+i+1),Double::sum);}
        return scores.entrySet().stream().sorted(Map.Entry.<String,Double>comparingByValue().reversed()).limit(Settings.LIMIT)
                .map(e->{SearchHit h=hits.get(e.getKey());return new SearchHit(h.path(),h.title(),h.text(),e.getValue());}).toList();
    }
    private void ensureVectorIndex() {
        Document definition=new Document("fields",List.of(new Document("type","vector").append("path","embedding")
                .append("numDimensions",Settings.VECTOR_DIMS).append("similarity","cosine")));
        Document index=new Document("name",Settings.VECTOR_INDEX).append("type","vectorSearch").append("definition",definition);
        try { db.runCommand(new Document("createSearchIndexes",Settings.CHUNKS).append("indexes",List.of(index)));System.out.println("Vektorindex skapat automatiskt."); }
        catch(Exception e){String msg=Objects.toString(e.getMessage(),""); if(msg.toLowerCase(Locale.ROOT).contains("already exists"))System.out.println("Vektorindex finns redan.");
            else System.err.println("Kunde inte skapa vektorindex automatiskt: "+msg+". Kontrollera Atlas Local Search/Vector Search-stöd.");}
    }
    private void clearCaches() {
        for(String pattern:List.of(Settings.PREFIX+"result:*",Settings.PREFIX+"qvec:*")) {
            String cursor="0";
            do {
                var batch=redis.scan(cursor,new redis.clients.jedis.params.ScanParams().match(pattern).count(500));
                cursor=batch.getCursor();
                if(!batch.getResult().isEmpty())redis.del(batch.getResult().toArray(String[]::new));
            } while(!"0".equals(cursor));
        }
        System.out.println("Sökcache och frågevektorer tömda efter import.");
    }
    List<String> history(){return redis.lrange(Settings.PREFIX+"recent:queries",0,19);}
    Map<String,String> stats(){Map<String,String> m=new LinkedHashMap<>(); for(String k:List.of("searches","cacheHits","cacheMisses","imports","chunks"))m.put(k,Objects.toString(redis.get(Settings.PREFIX+"stats:"+k),"0")); return m;}
    private static String sha256(String s) throws Exception {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));}
    @Override public void close(){redis.close();mongo.close();}
}
