package com.project.Transflow.translate.service;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class HtmlTranslationServiceTest {

    private TranslationService translationService;
    private HtmlTranslationService htmlTranslationService;

    @BeforeEach
    void setUp() {
        translationService = mock(TranslationService.class);
        htmlTranslationService = new HtmlTranslationService(translationService, new KoreanStylePostProcessor());
    }

    @Test
    void sendsWholeBodyHtmlInSingleRequestPreservingInlineTagsAndProtectedElements() {
        String dataUri = "data:image/png;base64," + "A".repeat(800);
        String html = "<!DOCTYPE html><html><head><style>.p{color:red;}</style></head><body>" +
                "<article>" +
                "<p>Scientists found <span>fossilized</span> bones in <a href=\"https://example.com\">Canada</a>.</p>" +
                "<p>Use <code>SELECT * FROM fossils;</code> to query.</p>" +
                "<img src=\"" + dataUri + "\" alt=\"fossil\">" +
                "<svg><path d=\"M0 0 L10 10\"/></svg>" +
                "<script>alert('xss');</script>" +
                "</article></body></html>";

        when(translationService.translateHtml(anyString(), eq("KO"), eq("EN"), eq("gloss-1")))
                .thenAnswer(invocation -> {
                    String sentHtml = invocation.getArgument(0);
                    // data URI와 svg/code 원본이 그대로 DeepL에 전송되지 않고 플레이스홀더로 보호됐는지 검증
                    assertFalse(sentHtml.contains("SELECT * FROM fossils;"));
                    assertFalse(sentHtml.contains("M0 0 L10 10"));
                    assertFalse(sentHtml.contains("AAAA"));
                    assertTrue(sentHtml.contains("<span>fossilized</span>"));
                    assertTrue(sentHtml.contains("<a href=\"https://example.com\">Canada</a>"));

                    return sentHtml
                            .replace("Scientists found <span>fossilized</span> bones in <a href=\"https://example.com\">Canada</a>.",
                                    "과학자들은 <a href=\"https://example.com\">캐나다</a>에서 <span>화석화된</span> 뼈를 발견했습니다.")
                            .replace("Use ", "조회하려면 ")
                            .replace(" to query.", "를 사용합니다.");
                });

        String result = htmlTranslationService.translateHtml(html, "KO", "EN", "gloss-1");

        // 단일 요청으로 전체 본문 번역 완료 확인
        verify(translationService, times(1)).translateHtml(anyString(), eq("KO"), eq("EN"), eq("gloss-1"));
        verify(translationService, never()).translate(anyString(), anyString(), anyString(), any());

        Document resultDoc = Jsoup.parse(result);
        // head 스타일 보존 및 script 제거
        assertEquals(".p{color:red;}", resultDoc.selectFirst("head style").data());
        assertEquals(0, resultDoc.select("script").size());

        // 평어체 변환 및 인라인 태그 보존
        String firstParagraphHtml = resultDoc.select("article p").get(0).html();
        assertTrue(firstParagraphHtml.contains("<a href=\"https://example.com\">캐나다</a>"));
        assertTrue(firstParagraphHtml.contains("<span>화석화된</span>"));
        assertTrue(firstParagraphHtml.contains("발견했다."));

        // 보호된 code / img data URI / svg 정확히 복원
        assertEquals("SELECT * FROM fossils;", resultDoc.selectFirst("code").text());
        assertEquals(dataUri, resultDoc.selectFirst("img").attr("src"));
        assertEquals("M0 0 L10 10", resultDoc.selectFirst("svg path").attr("d"));
        assertTrue(resultDoc.select("[data-tf-ph], [data-tf-src-ph]").isEmpty());
    }

    @Test
    void splitsOversizedBodyIntoHtmlBatchesKeepingDomStructure() {
        StringBuilder sb = new StringBuilder("<html><body><article>");
        for (int i = 0; i < 60; i++) {
            sb.append("<p class=\"para-").append(i).append("\">")
                    .append("Paragraph ").append(i).append(" ").append("content ".repeat(120))
                    .append("</p>");
        }
        sb.append("</article></body></html>");

        when(translationService.translateHtmlBatch(anyList(), eq("KO"), eq("EN"), isNull()))
                .thenAnswer(invocation -> {
                    List<String> batch = invocation.getArgument(0);
                    return batch.stream()
                            .map(item -> "번역된 내용입니다.")
                            .collect(java.util.stream.Collectors.toList());
                });

        String result = htmlTranslationService.translateHtml(sb.toString(), "KO", "EN", null);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> captor = ArgumentCaptor.forClass(List.class);
        verify(translationService, atLeast(2)).translateHtmlBatch(captor.capture(), eq("KO"), eq("EN"), isNull());
        for (List<String> batch : captor.getAllValues()) {
            assertTrue(batch.size() <= 50);
        }

        Document resultDoc = Jsoup.parse(result);
        assertEquals(60, resultDoc.select("article p").size());
        assertEquals("para-0", resultDoc.select("article p").get(0).className());
        assertEquals("번역된 내용이다.", resultDoc.select("article p").get(0).text());
        assertEquals("번역된 내용이다.", resultDoc.select("article p").get(59).text());
    }
}
