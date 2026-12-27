package com.project.Transflow.translate.service;

import com.project.Transflow.settings.service.ApiKeyService;
import com.project.Transflow.translate.dto.DeepLResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
public class TranslationService {

    private static final int MAX_RETRIES = 3;
    private static final int MAX_SINGLE_TEXT_CHARS = 50_000;
    private static final List<String> HTML_IGNORE_TAGS = List.of(
            "code", "pre", "script", "style", "noscript", "svg"
    );

    private final WebClient webClient;
    private final ApiKeyService apiKeyService;
    private final KoreanStylePostProcessor koreanStylePostProcessor;
    private final String modelType;

    @Autowired
    public TranslationService(
            @Value("${deepl.api.url}") String apiUrl,
            @Value("${deepl.api.model-type:quality_optimized}") String modelType,
            ApiKeyService apiKeyService,
            KoreanStylePostProcessor koreanStylePostProcessor) {
        this(
                WebClient.builder()
                        .baseUrl(apiUrl)
                        .codecs(configurer -> configurer.defaultCodecs().maxInMemorySize(10 * 1024 * 1024))
                        .build(),
                modelType,
                apiKeyService,
                koreanStylePostProcessor
        );
    }

    TranslationService(
            WebClient webClient,
            String modelType,
            ApiKeyService apiKeyService,
            KoreanStylePostProcessor koreanStylePostProcessor) {
        this.webClient = webClient;
        this.modelType = modelType != null ? modelType.trim() : "";
        this.apiKeyService = apiKeyService;
        this.koreanStylePostProcessor = koreanStylePostProcessor;
    }

    /**
     * DeepL API 키 조회 (DB에서 복호화)
     */
    private String getApiKey() {
        try {
            String dbApiKey = apiKeyService.getDecryptedDeepLApiKey();
            if (dbApiKey != null && !dbApiKey.isEmpty()) {
                return dbApiKey;
            }
        } catch (Exception e) {
            log.error("DB에서 API 키 조회 실패: {}", e.getMessage());
        }

        throw new RuntimeException("DeepL API 키가 설정되지 않았습니다. 시스템 설정에서 API 키를 등록해주세요.");
    }

    public String translate(String text, String targetLang, String sourceLang) {
        return translate(text, targetLang, sourceLang, null);
    }

    public String translate(String text, String targetLang, String sourceLang, String glossaryId) {
        if (text == null || text.trim().isEmpty()) {
            log.warn("빈 텍스트는 번역할 수 없습니다.");
            return text;
        }
        String textToTranslate = text;
        if (textToTranslate.length() > MAX_SINGLE_TEXT_CHARS) {
            log.warn("텍스트가 너무 깁니다 ({}자). 첫 {}자만 번역합니다.", textToTranslate.length(), MAX_SINGLE_TEXT_CHARS);
            textToTranslate = textToTranslate.substring(0, MAX_SINGLE_TEXT_CHARS);
        }
        List<String> translated = requestDeepLWithRetry(
                Collections.singletonList(textToTranslate),
                targetLang,
                sourceLang,
                glossaryId,
                false,
                MAX_RETRIES
        );
        return applyKoreanPlainStyle(translated.get(0), targetLang);
    }

    /**
     * 여러 텍스트를 한 번에 번역 (배치 번역)
     */
    public List<String> translateBatch(List<String> texts, String targetLang, String sourceLang) {
        return translateBatch(texts, targetLang, sourceLang, null);
    }

    public List<String> translateBatch(List<String> texts, String targetLang, String sourceLang, String glossaryId) {
        if (texts == null || texts.isEmpty()) {
            return new ArrayList<>();
        }
        List<String> validTexts = new ArrayList<>();
        for (String text : texts) {
            if (text != null && !text.trim().isEmpty()) {
                if (text.length() > MAX_SINGLE_TEXT_CHARS) {
                    log.warn("텍스트가 너무 깁니다 ({}자). 첫 {}자만 번역합니다.", text.length(), MAX_SINGLE_TEXT_CHARS);
                    text = text.substring(0, MAX_SINGLE_TEXT_CHARS);
                }
                validTexts.add(text);
            }
        }
        if (validTexts.isEmpty()) {
            log.warn("번역할 유효한 텍스트가 없습니다.");
            return new ArrayList<>();
        }

        List<String> translated = requestDeepLWithRetry(
                validTexts,
                targetLang,
                sourceLang,
                glossaryId,
                false,
                MAX_RETRIES
        );
        List<String> styled = new ArrayList<>(translated.size());
        for (String item : translated) {
            styled.add(applyKoreanPlainStyle(item, targetLang));
        }
        return styled;
    }

    /**
     * DeepL 공식 HTML 모드(tag_handling=html)로 단일 HTML 조각 번역.
     * 평어체 후처리는 DOM 텍스트 노드 단위로 안전하게 수행하기 위해 HtmlTranslationService에서 적용합니다.
     */
    public String translateHtml(String html, String targetLang, String sourceLang, String glossaryId) {
        if (html == null || html.trim().isEmpty()) {
            return html;
        }
        List<String> result = translateHtmlBatch(
                Collections.singletonList(html),
                targetLang,
                sourceLang,
                glossaryId
        );
        return result.isEmpty() ? html : result.get(0);
    }

    /**
     * DeepL 공식 HTML 모드(tag_handling=html)로 여러 HTML 조각 배치 번역.
     */
    public List<String> translateHtmlBatch(List<String> htmlChunks, String targetLang, String sourceLang, String glossaryId) {
        if (htmlChunks == null || htmlChunks.isEmpty()) {
            return new ArrayList<>();
        }
        return requestDeepLWithRetry(
                htmlChunks,
                targetLang,
                sourceLang,
                glossaryId,
                true,
                MAX_RETRIES
        );
    }

    private List<String> requestDeepLWithRetry(
            List<String> texts,
            String targetLang,
            String sourceLang,
            String glossaryId,
            boolean htmlMode,
            int maxRetries) {

        boolean useModelType = !modelType.isEmpty();
        boolean useGlossary = hasExplicitSourceLang(sourceLang) && glossaryId != null && !glossaryId.trim().isEmpty();
        int retryCount = 0;
        long baseDelay = 1000;

        while (retryCount <= maxRetries) {
            try {
                Map<String, Object> requestBody = buildRequestBody(
                        texts, targetLang, sourceLang, glossaryId, htmlMode, useModelType, useGlossary
                );

                String currentApiKey = getApiKey();
                DeepLResponse response = webClient.post()
                        .header(HttpHeaders.AUTHORIZATION, "DeepL-Auth-Key " + currentApiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(requestBody)
                        .retrieve()
                        .onStatus(status -> status.value() == 429, clientResponse -> clientResponse.createException())
                        .bodyToMono(DeepLResponse.class)
                        .block(Duration.ofMinutes(5));

                if (response != null && response.getTranslations() != null && !response.getTranslations().isEmpty()) {
                    List<String> results = new ArrayList<>(response.getTranslations().size());
                    String usedModel = null;
                    for (DeepLResponse.Translation translation : response.getTranslations()) {
                        if (usedModel == null && translation.getModel_type_used() != null) {
                            usedModel = translation.getModel_type_used();
                        }
                        results.add(translation.getText());
                    }
                    log.info("DeepL 번역 성공 - 모드: {}, 항목: {}개, 사용 모델: {}",
                            htmlMode ? "HTML" : "TEXT", results.size(), usedModel != null ? usedModel : "default");
                    return results;
                }

                throw new RuntimeException("번역 결과가 비어있습니다.");

            } catch (WebClientResponseException e) {
                int status = e.getStatusCode() != null ? e.getStatusCode().value() : -1;
                String responseBody = e.getResponseBodyAsString();

                if (status == 429) {
                    if (retryCount < maxRetries) {
                        long delay = baseDelay * (1L << retryCount);
                        log.warn("DeepL API Rate Limit (429) - {}초 대기 후 재시도 ({}/{})",
                                delay / 1000, retryCount + 1, maxRetries);
                        sleepForRetry(delay);
                        retryCount++;
                        continue;
                    }
                    log.error("DeepL API Rate Limit - 최대 재시도 횟수 초과");
                    throw new RuntimeException("DeepL API Rate Limit에 걸렸습니다. 잠시 후 다시 시도해주세요.");
                }

                if (status == 400) {
                    if (useModelType && (responseBody == null || responseBody.toLowerCase().contains("model_type"))) {
                        log.warn("DeepL model_type={} 요청이 400으로 거절되어 기본 모델로 폴백합니다: {}",
                                modelType, responseBody);
                        useModelType = false;
                        continue;
                    }
                    if (useGlossary && responseBody != null && responseBody.toLowerCase().contains("glossary")) {
                        log.warn("DeepL glossary_id={} 요청이 400으로 거절되어 용어집 없이 폴백합니다: {}",
                                glossaryId, responseBody);
                        useGlossary = false;
                        continue;
                    }
                    log.error("DeepL API 400 Bad Request - 응답: {}, targetLang: {}, sourceLang: {}, 항목 수: {}",
                            responseBody, targetLang, sourceLang, texts.size());
                    throw new RuntimeException("DeepL API 요청 형식 오류 (400): " +
                            (responseBody != null ? responseBody : e.getMessage()));
                }

                log.error("번역 API 호출 실패: {} - 상태 코드: {}, 응답: {}", e.getMessage(), status, responseBody);
                throw new RuntimeException("번역 중 오류 발생: " + e.getMessage());

            } catch (Exception e) {
                String errorMsg = e.getMessage();
                if (errorMsg != null && errorMsg.contains("429") && retryCount < maxRetries) {
                    long delay = baseDelay * (1L << retryCount);
                    log.warn("DeepL API Rate Limit (429) - {}초 대기 후 재시도 ({}/{})",
                            delay / 1000, retryCount + 1, maxRetries);
                    sleepForRetry(delay);
                    retryCount++;
                    continue;
                }
                log.error("번역 실패", e);
                throw new RuntimeException("번역 중 오류 발생: " + e.getMessage());
            }
        }

        throw new RuntimeException("번역 실패: 최대 재시도 횟수 초과");
    }

    private Map<String, Object> buildRequestBody(
            List<String> texts,
            String targetLang,
            String sourceLang,
            String glossaryId,
            boolean htmlMode,
            boolean useModelType,
            boolean useGlossary) {

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("text", texts);
        body.put("target_lang", targetLang.toUpperCase());

        if (hasExplicitSourceLang(sourceLang)) {
            body.put("source_lang", sourceLang.toUpperCase());
        }
        if (useGlossary) {
            body.put("glossary_id", glossaryId.trim());
        }
        if (htmlMode) {
            body.put("tag_handling", "html");
            body.put("ignore_tags", HTML_IGNORE_TAGS);
        }
        if (useModelType) {
            body.put("model_type", modelType);
        }
        return body;
    }

    private boolean hasExplicitSourceLang(String sourceLang) {
        return sourceLang != null
                && !sourceLang.trim().isEmpty()
                && !sourceLang.trim().equalsIgnoreCase("auto");
    }

    private void sleepForRetry(long delayMs) {
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("재시도 대기 중 인터럽트 발생", ie);
        }
    }

    private String applyKoreanPlainStyle(String translatedText, String targetLang) {
        if (translatedText == null) {
            return null;
        }
        if (targetLang == null || !"KO".equalsIgnoreCase(targetLang)) {
            return translatedText;
        }
        return koreanStylePostProcessor.toPlainStyle(translatedText);
    }
}
