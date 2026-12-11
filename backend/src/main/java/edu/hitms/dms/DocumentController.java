package edu.hitms.dms;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/documents")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Documents and approvals")
class DocumentController {
    record GrantRequest(@NotNull Boolean canEdit) {}
    record ReviewRequest(@NotNull DocumentService.Decision decision, @Size(max = 1000) String note) {}
    private final DocumentService documents;
    private final Accounts accounts;
    private final FileProcessor files;

    DocumentController(DocumentService documents, Accounts accounts, FileProcessor files) {
        this.documents = documents;
        this.accounts = accounts;
        this.files = files;
    }

    @GetMapping
    DocumentService.Page list(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) @Size(max = 300) String q,
        @RequestParam(required = false) String tag, @RequestParam(required = false) String author,
        @RequestParam(required = false) String format, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
        @RequestParam(defaultValue = "0") int page) {
        return documents.search(accounts.person(jwt), q, tag, author, format, from, to, page);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    DocumentService.Summary create(@AuthenticationPrincipal Jwt jwt, @RequestParam String title,
        @RequestParam(defaultValue = "") String tags, @RequestParam(defaultValue = "false") boolean restricted,
        @RequestParam(defaultValue = "false") boolean requiresApproval,
        @RequestPart MultipartFile file) {
        var actor = accounts.person(jwt);
        if (actor.role() == Accounts.Role.VIEWER) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if (title.isBlank() || title.length() > 160 || tags.length() > 400) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A title of up to 160 characters and tags of up to 400 characters are allowed");
        }
        return documents.create(actor, new DocumentService.Metadata(title, tags, restricted, requiresApproval), files.inspect(file));
    }

    @GetMapping("/review-queue")
    List<DocumentService.PendingReview> reviewQueue(@AuthenticationPrincipal Jwt jwt) {
        return documents.reviewQueue(accounts.person(jwt));
    }

    @GetMapping("/{id}")
    DocumentService.Detail detail(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return documents.detail(accounts.person(jwt), id);
    }

    @PatchMapping("/{id}")
    DocumentService.Summary update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
        @RequestBody @Valid DocumentService.Metadata metadata) {
        return documents.update(accounts.person(jwt), id, metadata);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        documents.delete(accounts.person(jwt), id);
    }

    @PostMapping(path = "/{id}/versions", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    DocumentService.Summary version(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestPart MultipartFile file) {
        var actor = accounts.person(jwt);
        documents.checkEdit(actor, id);
        return documents.newRevision(actor, id, files.inspect(file));
    }

    @PostMapping("/{id}/versions/{version}/restore")
    @ResponseStatus(HttpStatus.CREATED)
    DocumentService.Summary restore(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable int version) {
        return documents.restore(accounts.person(jwt), id, version);
    }

    @PostMapping("/{id}/versions/{version}/review")
    DocumentService.Summary review(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable int version,
        @RequestBody @Valid ReviewRequest review) {
        return documents.review(accounts.person(jwt), id, version, review.decision(), review.note());
    }

    @GetMapping("/{id}/versions/{version}/download")
    ResponseEntity<byte[]> download(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable int version) {
        var file = documents.download(accounts.person(jwt), id, version);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .header(HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.attachment().filename(file.filename(), StandardCharsets.UTF_8).build().toString())
            .body(file.bytes());
    }

    @PutMapping("/{id}/access/{username}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void grant(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable String username,
        @RequestBody @Valid GrantRequest grant) {
        documents.changeGrant(accounts.person(jwt), id, username, grant.canEdit());
    }

    @DeleteMapping("/{id}/access/{username}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable String username) {
        documents.changeGrant(accounts.person(jwt), id, username, null);
    }
}
