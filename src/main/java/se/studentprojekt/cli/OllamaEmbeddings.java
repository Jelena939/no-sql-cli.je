package se.studentprojekt.cli;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

final class OllamaEmbeddings {
    private static final ObjectMapper JSON=new ObjectMapper();
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    List<List<Double>> embed(List<String> inputs) throws Exception {
        ObjectNode body=JSON.createObjectNode().put("model",Settings.MODEL).put("truncate",false);
        ArrayNode input=body.putArray("input"); inputs.forEach(input::add);
        HttpRequest req=HttpRequest.newBuilder(URI.create(Settings.OLLAMA+"/api/embed"))
                .timeout(Duration.ofMinutes(3)).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build();
        HttpResponse<String> res=http.send(req,HttpResponse.BodyHandlers.ofString());
        if(res.statusCode()/100!=2) throw new IllegalStateException("Ollama svarade HTTP "+res.statusCode()+": "+res.body());
        JsonNode embeddings=JSON.readTree(res.body()).path("embeddings");
        List<List<Double>> result=new ArrayList<>();
        for(JsonNode row:embeddings) { List<Double> vector=new ArrayList<>(); row.forEach(v->vector.add(v.asDouble())); result.add(vector); }
        if(result.size()!=inputs.size()) throw new IllegalStateException("Ollama returnerade oväntat antal vektorer");
        return result;
    }
}
