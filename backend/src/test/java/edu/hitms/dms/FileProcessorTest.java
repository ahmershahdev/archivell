package edu.hitms.dms;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.client.RestClient;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

class FileProcessorTest {
    private static final byte[] BYTES = "hello".getBytes(UTF_8);
    private static final String HASH = "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824";
    private HttpServer server;
    private FileProcessor processor;

    @BeforeEach
    void startProcessor() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        processor = new FileProcessor(RestClient.builder(), "http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void stopProcessor() {
        server.stop(0);
    }

    @Test
    void verifiesBytesAndReturnsTheInspection() {
        respond(200, "{\"sha256\":\"" + HASH + "\",\"format\":\"txt\",\"text\":\"hello\"}");
        var result = processor.inspect(upload("notes.txt", BYTES));
        assertAll(() -> assertEquals("notes.txt", result.filename()), () -> assertEquals("txt", result.format()),
            () -> assertEquals("hello", result.text()), () -> assertEquals(HASH, result.sha256()),
            () -> assertArrayEquals(BYTES, result.bytes()));
    }

    @ParameterizedTest
    @CsvSource({
        "403, 422, Upload blocked by malware screening",
        "415, 415, This file type is unsupported",
        "422, 422, File contents could not be read",
        "500, 502, File processor could not complete the request",
        "503, 503, Upload screening is temporarily unavailable. Try again shortly."
    })
    void mapsProcessorFailuresWithoutLeakingTheResponse(int upstream, int expected, String reason) {
        respond(upstream, "{\"detail\":\"Internal upstream details\"}");
        assertFailure(upload("notes.txt", BYTES), expected, reason);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"sha256\":\"wrong\"}", ""})
    void rejectsMissingOrMismatchedInspection(String body) {
        respond(200, body);
        assertFailure(upload("notes.txt", BYTES), 502, "File integrity check failed");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "parent/notes.txt", "parent\\notes.txt", "notes\n.txt"})
    void rejectsInvalidNames(String filename) {
        MultipartFile upload = mock(MultipartFile.class);
        when(upload.getOriginalFilename()).thenReturn(filename);
        assertFailure(upload, 400, "Invalid file name");
        verify(upload, never()).isEmpty();
    }

    @Test
    void rejectsAnOverlongNameAndEmptyFile() {
        assertFailure(upload("x".repeat(252) + ".txt", BYTES), 400, "Invalid file name");
        assertFailure(upload("notes.txt", new byte[0]), 422, "The file is empty");
    }

    @Test
    void rejectsAnUnreadableUpload() throws IOException {
        MultipartFile upload = mock(MultipartFile.class);
        when(upload.getOriginalFilename()).thenReturn("notes.txt");
        when(upload.getBytes()).thenThrow(new IOException("Storage read failure"));
        assertFailure(upload, 400, "Could not read upload");
    }

    @Test
    void failsClosedOnProcessorConnectionFailure() {
        server.createContext("/inspect", exchange -> exchange.close());
        assertFailure(upload("notes.txt", BYTES), 503,
            "File processor is temporarily unavailable. Try again shortly.");
    }

    @Test
    void failsInsteadOfAcceptingUnverifiedBytesIfTheDigestProviderIsUnavailable() {
        try (var digest = mockStatic(MessageDigest.class)) {
            digest.when(() -> MessageDigest.getInstance("SHA-256")).thenThrow(new NoSuchAlgorithmException());
            var error = assertThrows(IllegalStateException.class, () -> FileProcessor.sha256(BYTES));
            assertInstanceOf(NoSuchAlgorithmException.class, error.getCause());
        }
    }

    private static MultipartFile upload(String name, byte[] bytes) {
        return new MockMultipartFile("file", name, "text/plain", bytes);
    }

    private void assertFailure(MultipartFile upload, int status, String reason) {
        var error = assertThrows(ResponseStatusException.class, () -> processor.inspect(upload));
        assertEquals(status, error.getStatusCode().value());
        assertEquals(reason, error.getReason());
    }

    private void respond(int status, String body) {
        byte[] response = body.getBytes(UTF_8);
        server.createContext("/inspect", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, response.length == 0 ? -1 : response.length);
                if (response.length != 0) exchange.getResponseBody().write(response);
            }
        });
    }
}
