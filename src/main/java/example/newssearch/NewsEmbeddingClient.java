package example.newssearch;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.List;
import java.util.Map;

@Component
class NewsEmbeddingClient {
    static final int DIMENSIONS = 1024;
    private final ObjectMapper mapper;
    private final RestClient searchClient;
    private final RestClient indexingClient;

    NewsEmbeddingClient(NewsSearchProperties properties, ObjectMapper mapper) {
        this.mapper = mapper;
        searchClient = NewsSearchConfiguration.client(properties.embeddingUrl(), 300, properties.embeddingQueryTimeoutMs());
        indexingClient = NewsSearchConfiguration.client(properties.embeddingUrl(), 500, 20_000);
    }

    float[] query(String text) {
        return embed(searchClient, List.of(text))[0];
    }

    float[][] articles(List<String> articles) {
        return embed(indexingClient, articles);
    }

    private float[][] embed(RestClient client, List<String> texts) {
        byte[] payload;
        try {
            payload = mapper.writeValueAsBytes(Map.of("inputs", texts, "truncate", true, "normalize", true));
        } catch (JacksonException e) {
            throw new RestClientException("Cannot encode news embeddings request", e);
        }
        float[][] vectors = client.post().uri("/embed").contentType(MediaType.APPLICATION_JSON)
                .body(payload).retrieve().body(float[][].class);
        if (vectors == null || vectors.length != texts.size()) {
            throw new RestClientException("Unexpected number of news embeddings");
        }
        for (float[] vector : vectors) {
            if (vector == null || vector.length != DIMENSIONS) {
                throw new RestClientException("Unexpected news embedding dimensions");
            }
            double normSquared = 0;
            for (float component : vector) {
                normSquared += (double) component * component;
            }
            if (!Double.isFinite(normSquared) || normSquared == 0) {
                throw new RestClientException("Invalid news embedding");
            }
        }
        return vectors;
    }
}
