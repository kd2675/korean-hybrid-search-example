package example.newssearch;

import java.time.LocalDateTime;

record NewsArticle(long id, String title, String content, LocalDateTime pubDate) {
}
