package example.newssearch;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.Stream;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "news.search", name = "indexing-enabled", havingValue = "true")
class NewsIndexSchedule {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final int PAGE_SIZE = 500;
    private static final int SCAN_PAGES = 4;

    private final NewsSearchProperties properties;
    private final NewsStore repository;
    private final NewsOpenSearch openSearch;
    private final NewsEmbeddingClient embeddings;
    private final NewsIndexLock namedLock;

    @Scheduled(initialDelay = 5_000, fixedDelayString = "${news.search.keyword-delay-ms:30000}")
    void refreshKeywords() {
        runLocked("index", () -> {
            openSearch.ensureResources(properties.vectorEnabled());
            LocalDateTime cutoff = cutoff();
            openSearch.indexMissing(repository.newest(cutoff, PAGE_SIZE));
            long after = openSearch.scanAfter();
            for (int page = 0; page < SCAN_PAGES; page++) {
                List<NewsArticle> articles = repository.scan(after, cutoff, PAGE_SIZE);
                openSearch.indexMissing(articles);
                if (articles.size() < PAGE_SIZE) {
                    openSearch.deleteExpired(cutoff);
                    openSearch.markKeywordScanCompleted();
                    openSearch.saveScanAfter(0);
                    break;
                }
                after = articles.getLast().id();
                openSearch.saveScanAfter(after);
            }
        });
    }

    @Scheduled(initialDelay = 15_000, fixedDelayString = "${news.search.embedding-delay-ms:3000}")
    void refreshEmbeddings() {
        if (!properties.vectorEnabled()) {
            return;
        }
        runLocked("embedding", () -> {
            LocalDateTime cutoff = cutoff();
            int halfBatch = properties.embeddingHalfBatch();
            // Include both ends of the queue so historical backfill cannot starve fresh news, or vice versa.
            List<NewsOpenSearch.PendingEmbedding> items = Stream.concat(
                    openSearch.pending(cutoff, halfBatch, false).stream(),
                    openSearch.pending(cutoff, halfBatch, true).stream()).distinct().toList();
            if (!items.isEmpty()) {
                float[][] vectors = embeddings.articles(items.stream().map(NewsOpenSearch.PendingEmbedding::input).toList());
                openSearch.putEmbeddings(items, vectors);
            }
        });
    }

    static LocalDateTime cutoff() {
        return LocalDateTime.now(SEOUL).minusDays(7);
    }

    private void runLocked(String kind, Runnable action) {
        try {
            namedLock.run("example:news-search:" + kind, action);
        } catch (Exception e) {
            // The next scheduled run retries from the stored scan cursor or the pending-vector query.
            log.warn("News search {} task failed: {}", kind, e.getClass().getSimpleName());
        }
    }
}
