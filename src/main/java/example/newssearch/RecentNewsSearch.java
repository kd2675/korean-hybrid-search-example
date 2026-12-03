package example.newssearch;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
class RecentNewsSearch {
    private final NewsSearchProperties properties;
    private final NewsStore store;
    private final NewsOpenSearch openSearch;
    private final NewsEmbeddingClient embeddings;
    private final MeterRegistry metrics;

    SearchResponse search(RecentNewsQuery request, boolean hybridRequested) {
        LocalDateTime cutoff = NewsIndexSchedule.cutoff();
        Candidates candidates = candidates(request, cutoff, hybridRequested);
        List<Long> ids = candidates.ids();
        List<Result> results = List.of();
        if (!ids.isEmpty()) {
            Map<Long, Result> articles = store.results(ids, cutoff).stream()
                    .collect(Collectors.toMap(Result::id, Function.identity()));
            results = ids.stream().filter(articles::containsKey).skip(request.offset()).limit(request.size())
                    .map(articles::get).toList();
        }
        if (results.isEmpty() && request.page() == 0 && properties.indexingEnabled() && !openSearch.keywordScanCompleted()) {
            throw new RestClientException("Initial news keyword scan is still running");
        }
        metrics.counter("news.search.responses", "mode", candidates.mode()).increment();
        return new SearchResponse(candidates.mode(), results);
    }

    private Candidates candidates(RecentNewsQuery request, LocalDateTime cutoff, boolean hybridRequested) {
        String mode = "bm25";
        if (hybridRequested && properties.vectorEnabled() && request.allowsVector()) {
            try {
                List<Long> ids = openSearch.search(request, cutoff, embeddings.query(request.text()));
                return new Candidates("hybrid", ids);
            } catch (RestClientException e) {
                mode = "bm25_fallback";
                log.debug("News hybrid search unavailable: {}", e.getClass().getSimpleName());
            }
        }
        return new Candidates(mode, openSearch.search(request, cutoff, null));
    }

    private record Candidates(String mode, List<Long> ids) {}

    record SearchResponse(String mode, List<Result> results) {}

    record Result(long id, String title, String link, LocalDateTime pubDate) {
    }
}
