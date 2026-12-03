package example.newssearch;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequiredArgsConstructor
class NewsSearchController {
    private final RecentNewsSearch search;

    @PostMapping("/api/news/search")
    RecentNewsSearch.SearchResponse search(@Valid @RequestBody RecentNewsQuery request,
                                           @RequestParam(defaultValue = "HYBRID") SearchMode mode) {
        if (request.offset() + request.size() > RecentNewsQuery.MAX_WINDOW) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Search page is out of range");
        }
        return search.search(request, mode == SearchMode.HYBRID);
    }

    @ExceptionHandler({RestClientException.class, DataAccessException.class})
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    void searchUnavailable() {
    }

    enum SearchMode { BM25, HYBRID }
}
