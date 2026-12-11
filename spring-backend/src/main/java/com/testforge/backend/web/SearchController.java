package com.testforge.backend.web;

import com.testforge.backend.retrieval.SearchService;
import com.testforge.backend.retrieval.SearchService.SearchResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /api/search?q=&k=} (B-031, FR-013). Returns the top-K pieces ordered by score. Validation
 * and the knowledge-base check live in {@link SearchService}, so this class only binds parameters.
 */
@RestController
public class SearchController {

    private final SearchService search;

    public SearchController(SearchService search) {
        this.search = search;
    }

    @GetMapping(path = "/api/search", produces = "application/json")
    public SearchResponse search(
            @RequestParam("q") String q,
            @RequestParam(name = "k", required = false) Integer k) {
        return search.search(q, k);
    }
}
