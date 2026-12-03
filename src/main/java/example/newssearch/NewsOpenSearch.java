package example.newssearch;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.jsoup.Jsoup;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
class NewsOpenSearch {
    private static final String SCAN_STATE = "/_doc/_scan";
    private static final String KEYWORD_SCAN_MARKER = "/_doc/_keyword_scan_complete";
    private static final String PIPELINE = "example-news-rrf-v1";
    private static final MediaType NDJSON = MediaType.parseMediaType("application/x-ndjson");
    private static final List<Map<String, String>> RANK_SORT = List.of(
            Map.of("_score", "desc"), Map.of("pubDate", "desc"), Map.of("newsId", "desc"));

    private final RestClient searchClient;
    private final RestClient indexClient;
    private final ObjectMapper mapper;
    private final String index;
    private final double minVectorScore;

    NewsOpenSearch(NewsSearchProperties properties, ObjectMapper mapper) {
        this.mapper = mapper;
        index = "/" + properties.index();
        minVectorScore = properties.minVectorScore();
        searchClient = NewsSearchConfiguration.client(properties.openSearchUrl(), 400, 1_600);
        indexClient = NewsSearchConfiguration.client(properties.openSearchUrl(), 500, 20_000);
    }

    List<Long> search(RecentNewsQuery request, LocalDateTime since, float[] vector) {
        Map<String, Object> lexical = lexicalQuery(request, since);
        if (vector == null) {
            return ids(post(searchClient, "/_search", Map.of(
                    "size", RecentNewsQuery.MAX_WINDOW, "_source", false, "track_total_hits", false,
                    "sort", RANK_SORT, "query", lexical)));
        }

        Map<String, Object> knn = Map.of("knn", Map.of("embedding", Map.of(
                "vector", vector, "k", RecentNewsQuery.MAX_WINDOW,
                "filter", Map.of("bool", Map.of("filter", filters(request, since))))));
        Map<String, Object> semantic = Map.of("function_score", Map.of(
                "query", knn, "min_score", minVectorScore));
        Map<String, Object> hybrid = Map.of("hybrid", Map.of(
                "pagination_depth", RecentNewsQuery.MAX_WINDOW, "queries", List.of(lexical, semantic)));
        return ids(post(searchClient, "/_search?search_pipeline=" + PIPELINE,
                Map.of("size", RecentNewsQuery.MAX_WINDOW, "_source", false, "query", hybrid)));
    }

    private Map<String, Object> lexicalQuery(RecentNewsQuery request, LocalDateTime since) {
        List<Object> must = new ArrayList<>();
        for (String term : request.requiredTerms()) {
            // Codes are exact-match filters, including when a Korean particle follows the code.
            if (!RecentNewsQuery.productCodes(term).stream().anyMatch(term::equalsIgnoreCase)) {
                must.add(phraseAcrossFields(term));
            }
        }
        if (request.requiredTerms().isEmpty()) {
            must.add(Map.of("multi_match", Map.of("query", request.text(), "type", "cross_fields",
                    "fields", List.of("title", "content"), "minimum_should_match", "2<70%")));
        }
        return Map.of("bool", Map.of("filter", filters(request, since), "must", must, "should", List.of(
                Map.of("match_phrase", Map.of("title", Map.of("query", request.text(), "boost", 4))),
                Map.of("multi_match", Map.of("query", request.text(), "fields", List.of("title.literal^3", "content.literal"),
                        "type", "best_fields", "operator", "and")))));
    }

    private Object phraseAcrossFields(String term) {
        return Map.of("multi_match", Map.of("query", term, "type", "phrase",
                "fields", List.of("title^2", "content", "title.literal^2", "content.literal")));
    }

    private Map<String, Object> after(LocalDateTime since) {
        return Map.of("range", Map.of("pubDate", Map.of("gte", since.toString())));
    }

    private List<Object> filters(RecentNewsQuery query, LocalDateTime since) {
        List<Object> filters = new ArrayList<>();
        filters.add(after(since));
        Set<String> codes = new LinkedHashSet<>(RecentNewsQuery.productCodes(query.text()));
        for (String term : query.requiredTerms()) {
            codes.addAll(RecentNewsQuery.productCodes(term));
        }
        for (String code : codes) {
            filters.add(Map.of("term", Map.of("codes", code)));
        }
        return filters;
    }

    private List<Long> ids(JsonNode result) {
        if (result == null || result.has("error") || result.path("timed_out").asBoolean()
                || result.path("_shards").path("failed").asInt() > 0 || !result.path("hits").path("hits").isArray()) {
            throw new RestClientException("Incomplete news search response");
        }
        List<Long> ids = new ArrayList<>();
        for (JsonNode hit : result.path("hits").path("hits")) {
            ids.add(Long.valueOf(hit.path("_id").asString()));
        }
        return ids;
    }

    void ensureResources(boolean vectorEnabled) {
        try {
            indexClient.head().uri(index).retrieve().toBodilessEntity();
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() != 404) {
                throw e;
            }
            putDefinition(index, "news-search/index.json");
        }
        if (vectorEnabled) {
            String url = "/_search/pipeline/" + PIPELINE;
            try {
                indexClient.get().uri(url).retrieve().toBodilessEntity();
            } catch (RestClientResponseException e) {
                if (e.getStatusCode().value() != 404) {
                    throw e;
                }
                putDefinition(url, "news-search/rrf-pipeline.json");
            }
        }
    }

    void checkIndex() {
        searchClient.head().uri(index).retrieve().toBodilessEntity();
    }

    private void putDefinition(String uri, String path) {
        try (InputStream definition = new ClassPathResource(path).getInputStream()) {
            indexClient.put().uri(uri).contentType(MediaType.APPLICATION_JSON)
                    .body(mapper.readTree(definition)).retrieve().toBodilessEntity();
        } catch (IOException | JacksonException e) {
            throw new RestClientException("Cannot load news search definition", e);
        }
    }

    long scanAfter() {
        JsonNode state = scanState(indexClient, SCAN_STATE);
        return state == null ? 0 : state.path("_source").path("scanAfter").asLong();
    }

    boolean keywordScanCompleted() {
        JsonNode state = scanState(searchClient, KEYWORD_SCAN_MARKER);
        return state != null && state.path("found").asBoolean();
    }

    private JsonNode scanState(RestClient client, String path) {
        try {
            return client.get().uri(index + path).retrieve().body(JsonNode.class);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().value() == 404) {
                return null;
            }
            throw e;
        }
    }

    void saveScanAfter(long id) {
        indexClient.put().uri(index + SCAN_STATE).body(Map.of("scanAfter", id)).retrieve().toBodilessEntity();
    }

    void markKeywordScanCompleted() {
        indexClient.put().uri(index + KEYWORD_SCAN_MARKER).body(Map.of("scanAfter", 0)).retrieve().toBodilessEntity();
    }

    void indexMissing(List<NewsArticle> articles) {
        if (articles.isEmpty()) {
            return;
        }
        List<Long> ids = articles.stream().map(NewsArticle::id).toList();
        JsonNode existing = post(indexClient, "/_mget?_source=false", Map.of("ids", ids));
        if (existing.path("docs").size() != ids.size()) {
            throw new RestClientException("Incomplete news multi-get response");
        }
        Set<Long> indexed = new HashSet<>();
        for (JsonNode result : existing.path("docs")) {
            if (result.has("error")) {
                throw new RestClientException("Incomplete news multi-get item");
            }
            if (result.path("found").asBoolean()) {
                indexed.add(Long.valueOf(result.path("_id").asString()));
            }
        }

        StringBuilder body = new StringBuilder();
        int operations = 0;
        for (NewsArticle article : articles) {
            if (!indexed.contains(article.id())) {
                String title = clean(article.title());
                String content = clean(article.content());
                body.append(lines(Map.of("create", Map.of("_id", Long.toString(article.id()))), Map.of(
                        "newsId", article.id(), "title", title, "content", content,
                        "codes", RecentNewsQuery.productCodes(title + "\n" + content),
                        "pubDate", article.pubDate().toString())));
                operations++;
            }
        }
        bulk(body, operations, "create", 409, false);
    }

    List<PendingEmbedding> pending(LocalDateTime since, int limit, boolean oldestFirst) {
        String direction = oldestFirst ? "asc" : "desc";
        JsonNode result = post(indexClient, "/_search", Map.of(
                "size", limit, "track_total_hits", false, "_source", List.of("title", "content"),
                "sort", List.of(Map.of("newsId", direction)),
                "query", Map.of("bool", Map.of("filter", List.of(after(since)),
                        "must_not", List.of(Map.of("exists", Map.of("field", "embedding")))))));
        List<Long> docIds = ids(result);
        List<PendingEmbedding> items = new ArrayList<>();
        int position = 0;
        for (JsonNode hit : result.path("hits").path("hits")) {
            JsonNode source = hit.path("_source");
            String title = source.path("title").asString();
            String content = source.path("content").asString();
            String input = (title + "\n" + content).strip();
            int length = input.codePointCount(0, input.length());
            if (length > 1200) {
                input = input.substring(0, input.offsetByCodePoints(0, 1200));
            }
            items.add(new PendingEmbedding(docIds.get(position++), input.isEmpty() ? "제목 없음" : input));
        }
        return items;
    }

    void putEmbeddings(List<PendingEmbedding> items, float[][] vectors) {
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            body.append(lines(Map.of("update", Map.of("_id", Long.toString(items.get(i).id()))),
                    Map.of("doc", Map.of("embedding", vectors[i]))));
        }
        bulk(body, items.size(), "update", 404, true);
    }

    void deleteExpired(LocalDateTime cutoff) {
        JsonNode response = post(indexClient, "/_delete_by_query?conflicts=proceed",
                Map.of("query", Map.of("range", Map.of("pubDate", Map.of("lt", cutoff.toString())))));
        if (response.path("timed_out").asBoolean() || !response.path("failures").isEmpty()) {
            throw new RestClientException("News search index cleanup was incomplete");
        }
    }

    private void bulk(StringBuilder body, int operations, String action, int toleratedStatus, boolean refresh) {
        if (body.isEmpty()) {
            return;
        }
        JsonNode result = indexClient.post().uri(index + "/_bulk" + (refresh ? "?refresh=wait_for" : ""))
                .contentType(NDJSON).body(body.toString().getBytes(StandardCharsets.UTF_8))
                .retrieve().body(JsonNode.class);
        if (result == null || !result.path("items").isArray() || result.path("items").size() != operations) {
            throw new RestClientException("Missing news bulk response");
        }
        for (JsonNode item : result.path("items")) {
            int status = item.path(action).path("status").asInt();
            if ((status < 200 || status >= 300) && status != toleratedStatus) {
                throw new RestClientException("News search bulk " + action + " failed with status " + status);
            }
        }
    }

    private JsonNode post(RestClient client, String path, Object payload) {
        JsonNode response = client.post().uri(index + path).contentType(MediaType.APPLICATION_JSON)
                .body(payload).retrieve().body(JsonNode.class);
        if (response == null) {
            throw new RestClientException("Empty news index response");
        }
        return response;
    }

    private String lines(Object... entries) {
        StringBuilder result = new StringBuilder();
        for (Object entry : entries) {
            try {
                result.append(mapper.writeValueAsString(entry)).append('\n');
            } catch (JacksonException e) {
                throw new RestClientException("Cannot encode news OpenSearch request", e);
            }
        }
        return result.toString();
    }

    private static String clean(String text) {
        return text == null ? "" : Jsoup.parseBodyFragment(text).text();
    }

    record PendingEmbedding(long id, String input) {
    }
}
