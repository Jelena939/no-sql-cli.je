package se.studentprojekt.cli;

import io.github.cdimascio.dotenv.Dotenv;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

final class Settings {
    private static final Dotenv ENV = Dotenv.configure().ignoreIfMissing().load();
    static String get(String key) {
        String value = ENV.get(key);
        if (value == null) value = System.getenv(key);
        if (value == null) throw new IllegalStateException("Saknar "+key+". Kopiera .env.example till .env och fyll i inställningarna.");
        return value;
    }
    static String getOr(String key, String fallback) {
        String value=ENV.get(key); if(value==null)value=System.getenv(key); return value==null?fallback:value;
    }
    private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+","%20"); }
    private static String buildMongoUri() {
        String host=get("MONGO_HOST"); int port=Integer.parseInt(get("MONGO_PORT"));
        String user=getOr("MONGO_USER",""); String password=getOr("MONGO_PASSWORD","");
        String authSource=getOr("MONGO_AUTH_SOURCE","admin");
        String auth=user.isBlank()?"":encode(user)+":"+encode(password)+"@";
        return "mongodb://"+auth+host+":"+port+"/?authSource="+encode(authSource)+"&directConnection=true";
    }
    static int integer(String key) { return Integer.parseInt(get(key)); }
    static double decimal(String key) { return Double.parseDouble(get(key)); }
    static final String MONGO_HOST=get("MONGO_HOST");
    static final int MONGO_PORT=integer("MONGO_PORT");
    static final String MONGO_URI=getOr("MONGODB_URI",buildMongoUri());
    static final String DB=get("MONGO_DATABASE");
    static final String DOCS=get("MONGODB_DOCUMENTS_COLLECTION");
    static final String CHUNKS=get("MONGODB_CHUNKS_COLLECTION");
    static final String REDIS_HOST=get("REDIS_HOST");
    static final int REDIS_PORT=integer("REDIS_PORT");
    static final String REDIS_PASSWORD=get("REDIS_PASSWORD");
    static final String PREFIX=get("REDIS_PREFIX");
    static final String OLLAMA=get("OLLAMA_URL");
    static final String MODEL=get("EMBEDDING_MODEL");
    static final int CHUNK_TOKENS=integer("CHUNK_TARGET_TOKENS");
    static final int CHUNK_OVERLAP_TOKENS=integer("CHUNK_OVERLAP_TOKENS");
    static final double MIN_SIMILARITY=decimal("VECTOR_MIN_SIMILARITY");
    static final String VECTOR_INDEX=get("VECTOR_INDEX_NAME");
    static final int VECTOR_DIMS=integer("VECTOR_DIMENSIONS");
    static final int RESULT_TTL=integer("RESULT_CACHE_TTL_SECONDS");
    static final int VECTOR_TTL=integer("QUERY_VECTOR_TTL_SECONDS");
    static final int LIMIT=integer("SEARCH_RESULT_LIMIT");
    private Settings() { }
}
