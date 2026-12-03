package example.newssearch;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Repository
class NewsStore {
    private static final RowMapper<NewsArticle> INDEX_ROW = (row, num) -> new NewsArticle(
            row.getLong("id"), row.getString("title"), row.getString("content"),
            row.getObject("pubDate", LocalDateTime.class));

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    NewsStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.named = new NamedParameterJdbcTemplate(jdbc);
    }

    List<NewsArticle> newest(LocalDateTime cutoff, int limit) {
        return jdbc.query("""
                SELECT id, title, content, pubDate
                FROM NEWS WHERE pubDate >= ?
                ORDER BY id DESC LIMIT ?
                """, INDEX_ROW, cutoff, limit);
    }

    List<NewsArticle> scan(long afterId, LocalDateTime cutoff, int limit) {
        return jdbc.query("""
                SELECT id, title, content, pubDate
                FROM NEWS WHERE id > ? AND pubDate >= ?
                ORDER BY id ASC LIMIT ?
                """, INDEX_ROW, afterId, cutoff, limit);
    }

    List<RecentNewsSearch.Result> results(List<Long> ids, LocalDateTime cutoff) {
        return named.query("""
                SELECT id, title, link, pubDate FROM NEWS
                WHERE id IN (:ids) AND pubDate >= :cutoff
                """, Map.of("ids", ids, "cutoff", cutoff), (row, num) ->
                new RecentNewsSearch.Result(row.getLong("id"), row.getString("title"),
                        row.getString("link"), row.getObject("pubDate", LocalDateTime.class)));
    }
}
