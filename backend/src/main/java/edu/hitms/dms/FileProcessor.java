package edu.hitms.dms;

import java.io.IOException;
import java.net.http.HttpClient;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Component
class FileProcessor {
    private static final Logger log = LoggerFactory.getLogger(FileProcessor.class);
    record Inspection(String sha256, String format, String text) {}
    record FileData(String filename, String sha256, String format, String text, byte[] bytes) {}
    private final RestClient processor;

    FileProcessor(RestClient.Builder client, @Value("${dms.processor-url}") String url) {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(3)).build());
        // Allow time for the scanner's connect/read budgets and document parsing within one request.
        factory.setReadTimeout(Duration.ofSeconds(35));
        processor = client.baseUrl(url).requestFactory(factory).build();
    }

    FileData inspect(MultipartFile upload) {
        var name = upload.getOriginalFilename();
        if (name == null || name.isBlank() || name.length() > 255 || name.matches("(?s).*[\\\\/\\p{Cntrl}].*")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid file name");
        }
        if (upload.isEmpty()) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "The file is empty");
        try {
            var bytes = upload.getBytes();
            var info = processor.post().uri(builder -> builder.path("/inspect").queryParam("filename", "{name}").build(name))
                .contentType(MediaType.APPLICATION_OCTET_STREAM).body(bytes).retrieve().body(Inspection.class);
            if (info == null || !sha256(bytes).equals(info.sha256())) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "File integrity check failed");
            }
            return new FileData(name, info.sha256(), info.format(), info.text(), bytes);
        } catch (RestClientResponseException error) {
            if (error.getStatusCode().value() == 403) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Upload blocked by malware screening");
            }
            if (error.getStatusCode().value() == 503) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Upload screening is temporarily unavailable. Try again shortly.");
            }
            if (error.getStatusCode().value() == 415) {
                throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "This file type is unsupported");
            }
            if (error.getStatusCode().value() == 422) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "File contents could not be read");
            }
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "File processor could not complete the request");
        } catch (IOException error) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Could not read upload", error);
        } catch (RestClientException error) {
            log.warn("File processor request failed ({})", error.getMostSpecificCause().getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "File processor is temporarily unavailable. Try again shortly.", error);
        }
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
