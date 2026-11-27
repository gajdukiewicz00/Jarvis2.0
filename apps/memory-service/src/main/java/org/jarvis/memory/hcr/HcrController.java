package org.jarvis.memory.hcr;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/memory/hcr")
public class HcrController {
    private final HcrService service;
    public HcrController(HcrService service) { this.service = service; }
    @PostMapping("/memories") @ResponseStatus(HttpStatus.CREATED)
    public HcrApi.Memory create(Authentication auth, @Valid @RequestBody HcrApi.WriteRequest request) {
        return service.create(owner(auth), request);
    }
    @GetMapping("/memories/{id}")
    public HcrApi.Memory get(Authentication auth, @PathVariable String id) { return service.get(owner(auth), id); }
    @PutMapping("/memories/{id}")
    public HcrApi.Memory update(Authentication auth, @PathVariable String id, @Valid @RequestBody HcrApi.UpdateRequest request) {
        return service.update(owner(auth), id, request);
    }
    @PostMapping("/search")
    public HcrApi.SearchResponse search(Authentication auth, @Valid @RequestBody HcrApi.SearchRequest request) {
        return service.search(owner(auth), request);
    }
    private String owner(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            throw new HcrException(401, "UNAUTHORIZED", "Authentication required");
        }
        return auth.getName();
    }
}
