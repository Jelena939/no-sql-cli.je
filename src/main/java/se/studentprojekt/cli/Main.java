package se.studentprojekt.cli;

import picocli.CommandLine;
import picocli.CommandLine.*;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Path;
import java.util.*;

@Command(name="city_search", mixinStandardHelpOptions=true, description="Lokal dokument- och semantisk sökning.",
        subcommands={Main.Check.class,Main.Import.class,Main.Search.class,Main.VSearch.class,Main.HSearch.class,Main.History.class,Main.Stats.class})
public class Main implements Runnable {
    public static void main(String[] args) {
        if(args.length==0){interactive();return;}
        System.exit(new CommandLine(new Main()).execute(args));
    }
    private static void interactive() {
        System.out.println("Lokal dokument- och semantisk sökning. Skriv help för kommandon, exit för att avsluta.");
        try(BufferedReader reader=new BufferedReader(new InputStreamReader(System.in))) {
            while(true) {
                System.out.print("city_search> "); System.out.flush();
                String line=reader.readLine(); if(line==null)break;
                line=line.trim(); if(line.isEmpty())continue;
                if(line.equalsIgnoreCase("exit")||line.equalsIgnoreCase("quit"))break;
                if(line.equalsIgnoreCase("help")||line.equals("?")){new CommandLine(new Main()).usage(System.out);continue;}
                try { new CommandLine(new Main()).execute(splitLine(line)); }
                catch(Exception e){System.err.println("Fel: "+e.getMessage());}
            }
        } catch(java.io.IOException e) { System.err.println("Kunde inte läsa kommando: "+e.getMessage()); }
        System.out.println("CLI avslutad.");
    }
    private static String[] splitLine(String line) {
        List<String> parts=new ArrayList<>(); StringBuilder part=new StringBuilder(); char quote=0; boolean escaped=false;
        for(char c:line.toCharArray()) {
            if(escaped){part.append(c);escaped=false;continue;}
            if(c=='\\'&&quote=='"'){escaped=true;continue;}
            if((c=='"'||c=='\'')&&(quote==0||quote==c)){quote=quote==0?c:0;continue;}
            if(Character.isWhitespace(c)&&quote==0){if(part.length()>0){parts.add(part.toString());part.setLength(0);}continue;}
            part.append(c);
        }
        if(quote!=0)System.out.println("Obs: citattecken saknas i slutet; tolkar resten ändå.");
        if(part.length()>0)parts.add(part.toString()); return parts.toArray(String[]::new);
    }
    public void run(){new CommandLine(this).usage(System.out);}

    static abstract class ServiceCommand implements Runnable {
        void withService(java.util.function.Consumer<ProjectService> work) {
            try(ProjectService service=new ProjectService()){work.accept(service);}
            catch(Exception e){System.err.println("Fel: "+e.getMessage()); throw new ParameterException(new CommandLine(new Main()),e.getMessage(),e);}
        }
        String query(List<String> terms){return String.join(" ",terms);}
        void print(List<SearchHit> hits){
            if(hits.isEmpty()){System.out.println("Inga träffar.");return;}
            for(int i=0;i<hits.size();i++){SearchHit h=hits.get(i);System.out.printf("%n%d. %s | poäng %.4f%n   %s%n   %s%n",i+1,h.title(),h.score(),h.path(),h.text());}
        }
    }
    @Command(name="check", description="Kontrollera anslutning till MongoDB, Redis och Ollama.")
    static class Check implements java.util.concurrent.Callable<Integer> {
        public Integer call() {
            int failures=0;
            try(com.mongodb.client.MongoClient client=com.mongodb.client.MongoClients.create(Settings.MONGO_URI)) {
                client.getDatabase("admin").runCommand(new org.bson.Document("ping",1));
                System.out.println("MongoDB: OK ("+Settings.MONGO_HOST+":"+Settings.MONGO_PORT+")");
            } catch(Exception e) { failures++; System.out.println("MongoDB: FEL - "+shortMessage(e)); }
            try(redis.clients.jedis.Jedis jedis=new redis.clients.jedis.Jedis(Settings.REDIS_HOST,Settings.REDIS_PORT)) {
                if(!Settings.REDIS_PASSWORD.isBlank())jedis.auth(Settings.REDIS_PASSWORD);
                String pong=jedis.ping();
                if(!"PONG".equalsIgnoreCase(pong))throw new IllegalStateException("oväntat svar: "+pong);
                System.out.println("Redis: OK ("+Settings.REDIS_HOST+":"+Settings.REDIS_PORT+")");
            } catch(Exception e) { failures++; System.out.println("Redis: FEL - "+shortMessage(e)); }
            try {
                var request=java.net.http.HttpRequest.newBuilder(java.net.URI.create(Settings.OLLAMA+"/api/tags"))
                        .timeout(java.time.Duration.ofSeconds(5)).GET().build();
                var response=java.net.http.HttpClient.newHttpClient().send(request,java.net.http.HttpResponse.BodyHandlers.ofString());
                if(response.statusCode()/100!=2)throw new IllegalStateException("HTTP "+response.statusCode());
                System.out.println("Ollama: OK ("+Settings.OLLAMA+")");
                var models=new com.fasterxml.jackson.databind.ObjectMapper().readTree(response.body()).path("models");
                boolean found=false;
                for(var model:models)if(model.path("name").asText().split(":")[0].equals(Settings.MODEL)){found=true;break;}
                if(found)System.out.println("Embedding-modell "+Settings.MODEL+": OK");
                else System.out.println("Embedding-modell "+Settings.MODEL+": SAKNAS (hämta med: ollama pull "+Settings.MODEL+")");
            } catch(Exception e) { failures++; System.out.println("Ollama: FEL - "+shortMessage(e)); }
            if(failures==0)System.out.println("Alla tre tjänster svarar.");
            else System.out.println(failures+" tjänst(er) svarar inte.");
            return failures==0?0:1;
        }
        private static String shortMessage(Exception e) { return e.getMessage()==null?e.getClass().getSimpleName():e.getMessage(); }
    }
    @Command(name="import",description="Importera en fil eller katalog med .txt/.md-filer.")
    static class Import extends ServiceCommand {
        @Parameters(index="0",paramLabel="PATH") Path path;
        public void run(){withService(s->{try{System.out.printf("Nya/uppdaterade dokument: %d%n",s.importPath(path));}catch(Exception e){throw new RuntimeException(e);}});}
    }
    @Command(name="search",description="Sök med MongoDB fulltext.")
    static class Search extends ServiceCommand {
        @Parameters(arity="1..*",paramLabel="QUERY") List<String> terms;
        public void run(){withService(s->{try{print(s.search("search",query(terms)));}catch(Exception e){throw new RuntimeException(e);}});}
    }
    @Command(name="vsearch",description="Semantisk sökning med lokal Ollama-embedding.")
    static class VSearch extends ServiceCommand {
        @Parameters(arity="1..*",paramLabel="QUERY") List<String> terms;
        public void run(){withService(s->{try{print(s.search("vsearch",query(terms)));}catch(Exception e){throw new RuntimeException(e);}});}
    }
    @Command(name="hsearch",description="Hybrid fulltext- och vektorsökning.")
    static class HSearch extends ServiceCommand {
        @Parameters(arity="1..*",paramLabel="QUERY") List<String> terms;
        public void run(){withService(s->{try{print(s.search("hsearch",query(terms)));}catch(Exception e){throw new RuntimeException(e);}});}
    }
    @Command(name="history",description="Visa senaste sökfrågor; använd --run N för att köra en igen.")
    static class History extends ServiceCommand {
        @Option(names="--run",description="Kör historikpost med 1-baserat nummer.") int runIndex;
        public void run(){withService(s->{List<String> h=s.history();if(runIndex>0){if(runIndex>h.size())throw new ParameterException(new CommandLine(new Main()),"Historiknumret finns inte.");try{print(s.search("vsearch",h.get(runIndex-1).replaceAll("\\s+"," ")));}catch(Exception e){throw new RuntimeException(e);}return;} for(int i=0;i<h.size();i++)System.out.printf("%d. %s%n",i+1,h.get(i));if(h.isEmpty())System.out.println("Ingen sökhistorik ännu.");});}
    }
    @Command(name="stats",description="Visa Redis-räknare för sökningar, cache och importer.")
    static class Stats extends ServiceCommand {
        public void run(){withService(s->s.stats().forEach((k,v)->System.out.printf("%s: %s%n",k,v)));}
    }
}
