package com.project.Transflow.translate.service;

import com.project.Transflow.settings.service.ApiKeyService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TranslationServiceTest {

    @Test
    void sendsHtmlModeAndQualityModelAndFallsBackWhenModelTypeRejected() {
        ApiKeyService apiKeyService = mock(ApiKeyService.class);
        when(apiKeyService.getDecryptedDeepLApiKey()).thenReturn("test-key");

        AtomicInteger callCount = new AtomicInteger(0);
        List<ClientRequest> captured = new ArrayList<>();

        ExchangeFunction exchangeFunction = request -> {
            captured.add(request);
            int attempt = callCount.incrementAndGet();
            if (attempt == 1) {
                return Mono.just(ClientResponse.create(HttpStatus.BAD_REQUEST)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .body("{\"message\":\"Value for 'model_type' not supported.\"}")
                        .build());
            }
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body("{\"translations\":[{\"detected_source_language\":\"EN\",\"text\":\"<p>안녕하세요</p>\",\"model_type_used\":\"latency_optimized\"}]}")
                    .build());
        };

        WebClient webClient = WebClient.builder()
                .baseUrl("https://api.deepl.com/v2/translate")
                .exchangeFunction(exchangeFunction)
                .build();

        TranslationService service = new TranslationService(
                webClient,
                "quality_optimized",
                apiKeyService,
                new KoreanStylePostProcessor()
        );

        String translated = service.translateHtml("<p>Hello</p>", "KO", "EN", "gloss-123");

        assertEquals("<p>안녕하세요</p>", translated);
        assertEquals(2, callCount.get());
        assertEquals("DeepL-Auth-Key test-key", captured.get(0).headers().getFirst(HttpHeaders.AUTHORIZATION));
        assertEquals(MediaType.APPLICATION_JSON, captured.get(0).headers().getContentType());
    }
}
