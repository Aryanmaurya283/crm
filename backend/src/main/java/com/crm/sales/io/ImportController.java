package com.crm.sales.io;

import com.crm.identity.security.CurrentUser;
import com.crm.shared.web.ApiException;
import java.io.IOException;
import java.io.InputStream;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/imports")
public class ImportController {

    private final ContactImport contactImport;

    public ImportController(ContactImport contactImport) {
        this.contactImport = contactImport;
    }

    /**
     * Upload a CSV of contacts (multipart field {@code file}, at most 5 MB and 5,000 rows). Call with
     * {@code dryRun=true} first to show the user what will happen, then without it to import.
     */
    @PostMapping(path = "/contacts", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('IMPORT_DATA')")
    public ContactImport.Result contacts(@AuthenticationPrincipal CurrentUser me,
                                         @RequestPart("file") MultipartFile file,
                                         @RequestParam(defaultValue = "false") boolean dryRun) throws IOException {
        if (file.isEmpty()) {
            throw ApiException.badRequest("EMPTY_FILE", "The file is empty.");
        }
        try (InputStream in = file.getInputStream()) {
            return contactImport.run(me, in, dryRun);
        }
    }
}
