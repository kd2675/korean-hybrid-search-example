package example.newssearch;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.ResourceAccessException;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RecentNewsSearchTest {
    private final NewsStore store = mock(NewsStore.class);
    private final NewsOpenSearch openSearch = mock(NewsOpenSearch.class);
    private final NewsEmbeddingClient embeddings = mock(NewsEmbeddingClient.class);
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final RecentNewsSearch search = new RecentNewsSearch(
            new NewsSearchProperties(false, true, "", "", "example-news-v1", 0.75, 2200, 4),
            store, openSearch, embeddings, metrics);

    @Test
    void preservesEngineRanksAndReturnsOnlyArticlesStillInTheSource() {
        RecentNewsQuery request = new RecentNewsQuery("미국 반도체 수출 제한", null, null, null);
        float[] vector = new float[]{1};
        when(embeddings.query(request.text())).thenReturn(vector);
        when(openSearch.search(eq(request), any(), same(vector)))
                .thenReturn(List.of(5L, 2L, 3L, 4L));
        when(store.results(anyList(), any())).thenReturn(List.of(article(4), article(2), article(3)));

        var response = search.search(request, true);
        assertThat(response.mode()).isEqualTo("hybrid");
        assertThat(response.results()).extracting(RecentNewsSearch.Result::id).containsExactly(2L, 3L, 4L);
    }

    @Test
    void usesKeywordResultsWhenEmbeddingTimesOut() {
        RecentNewsQuery request = new RecentNewsQuery("삼성전자 반도체", null, null, null);
        when(embeddings.query(request.text())).thenThrow(new ResourceAccessException("test timeout"));
        when(openSearch.search(eq(request), any(), isNull()))
                .thenReturn(List.of(1L));
        when(store.results(eq(List.of(1L)), any())).thenReturn(List.of(article(1)));

        var response = search.search(request, true);
        assertThat(response.mode()).isEqualTo("bm25_fallback");
        assertThat(response.results()).extracting(RecentNewsSearch.Result::id).containsExactly(1L);
        assertThat(metrics.get("news.search.responses").tag("mode", "bm25_fallback").counter().count()).isEqualTo(1);
    }

    @Test
    void signalsAnIncompleteInitialScanOnlyForAnEmptyFirstPage() {
        RecentNewsSearch duringIndexing = new RecentNewsSearch(
                new NewsSearchProperties(true, true, "", "", "example-news-v1", 0.75, 2200, 4),
                store, openSearch, embeddings, metrics);
        RecentNewsQuery firstPage = new RecentNewsQuery("삼성전자", null, 0, 5);
        RecentNewsQuery nextPage = new RecentNewsQuery("삼성전자", null, 1, 5);
        when(openSearch.search(any(), any(), isNull())).thenReturn(List.of());

        assertThatThrownBy(() -> duringIndexing.search(firstPage, true)).isInstanceOf(RestClientException.class);
        assertThat(duringIndexing.search(nextPage, true).results()).isEmpty();
        when(openSearch.keywordScanCompleted()).thenReturn(true);
        assertThat(duringIndexing.search(firstPage, true).results()).isEmpty();
    }

    @Test
    void doesNotEmbedExplicitAndQueries() {
        RecentNewsQuery request = new RecentNewsQuery("삼성전자,HBM4", List.of("삼성전자", "HBM4"), 0, 5);
        when(openSearch.search(eq(request), any(), isNull()))
                .thenReturn(List.of());
        assertThat(search.search(request, true).mode()).isEqualTo("bm25");
        verifyNoInteractions(embeddings);
        assertThat(RecentNewsQuery.productCodes("H20를 HBM4 HBM4E RTX-5090"))
                .containsExactly("h20", "hbm4", "hbm4e", "rtx-5090");
    }

    @Test
    void explicitBm25SkipsEmbeddingsForSentenceQueries() {
        RecentNewsQuery request = new RecentNewsQuery("첨단 반도체 수출 통제", null, 0, 5);
        when(openSearch.search(eq(request), any(), isNull())).thenReturn(List.of(2L));
        when(store.results(eq(List.of(2L)), any())).thenReturn(List.of(article(2)));

        var response = search.search(request, false);
        assertThat(response.mode()).isEqualTo("bm25");
        assertThat(response.results()).extracting(RecentNewsSearch.Result::id).containsExactly(2L);
        verifyNoInteractions(embeddings);
    }

    private RecentNewsSearch.Result article(long id) {
        return new RecentNewsSearch.Result(id, "제목", "https://example.org", LocalDateTime.now());
    }
}
