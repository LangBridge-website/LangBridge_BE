package com.project.Transflow.translate.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeVisitor;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * HTML 구조를 유지하면서 DeepL 공식 HTML 모드(tag_handling=html)로 문맥 단위 번역하는 서비스
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HtmlTranslationService {

    private static final int MAX_CHUNK_BYTES = 40_000;
    private static final int MAX_BATCH_ITEMS = 50;

    private static final String PROTECTED_TAG_SELECTOR =
            "style, svg, canvas, audio, video, iframe, code, pre";
    private static final String PLACEHOLDER_ATTR = "data-tf-ph";
    private static final String SRC_PLACEHOLDER_ATTR = "data-tf-src-ph";
    private static final String SRCSET_PLACEHOLDER_ATTR = "data-tf-srcset-ph";
    private static final int HEAVY_ATTR_THRESHOLD = 500;

    private static final Set<String> SKIP_STYLE_TAGS = Set.of(
            "script", "style", "noscript", "code", "pre", "svg"
    );

    private final TranslationService translationService;
    private final KoreanStylePostProcessor koreanStylePostProcessor;

    /**
     * HTML을 파싱하여 본문 텍스트만 DeepL HTML 모드로 번역하고 HTML 구조·CSS는 유지
     */
    public String translateHtml(String html, String targetLang, String sourceLang) {
        return translateHtml(html, targetLang, sourceLang, null);
    }

    public String translateHtml(String html, String targetLang, String sourceLang, String glossaryId) {
        if (html == null || html.trim().isEmpty()) {
            return html;
        }

        try {
            log.info("HTML 번역 시작 - Target: {}, Source: {}, HTML 길이: {}자", targetLang, sourceLang, html.length());

            Document doc = Jsoup.parse(html);
            doc.outputSettings().prettyPrint(false);

            // 1. 보안 및 동적 스크립트 제거
            sanitizeDocument(doc);

            Element body = doc.body();
            if (body == null || body.text().trim().isEmpty()) {
                log.info("번역할 텍스트가 없어 원본 HTML을 반환합니다.");
                return doc.outerHtml();
            }

            // 2. 비번역/대용량 요소(svg, style, code, pre, data URI 등)를 경량 플레이스홀더로 보호
            PlaceholderStore placeholders = protectNonTranslatableElements(body);

            try {
                // 3. DeepL tag_handling=html 모드로 본문 번역 (가능한 한 통째로, 초대형 문서는 블록 청크 배치)
                translateBodyHtml(body, targetLang, sourceLang, glossaryId);

                // 4. 한국어 평어체 후처리 (DOM 텍스트 노드 단위 적용으로 HTML 태그/속성 보존)
                if ("KO".equalsIgnoreCase(targetLang)) {
                    applyKoreanPlainStyleToBody(body);
                }
            } finally {
                // 5. 보호했던 비번역/대용량 요소 및 속성 복원
                restorePlaceholders(body, placeholders);
            }

            // 6. 혹시 모를 스크립트 재제거
            doc.select("script, noscript").remove();

            log.info("HTML 번역 완료");
            return doc.outerHtml();

        } catch (Exception e) {
            log.error("HTML 번역 실패", e);
            throw new RuntimeException("HTML 번역 중 오류 발생: " + e.getMessage(), e);
        }
    }

    private void sanitizeDocument(Document doc) {
        doc.select("script, noscript").remove();
        doc.select("link[rel='preload'][as='script']").remove();
        doc.select("link[rel='modulepreload']").remove();
        doc.select("script[type='module']").remove();
        doc.select("script[type='text/javascript']").remove();

        doc.select("*").forEach(element -> {
            List<Attribute> attrsToRemove = new ArrayList<>();
            element.attributes().forEach(attr -> {
                if (attr.getKey().toLowerCase().startsWith("on")) {
                    attrsToRemove.add(attr);
                }
            });
            attrsToRemove.forEach(attr -> element.removeAttr(attr.getKey()));
        });

        doc.select("[data-reactroot]").removeAttr("data-reactroot");
        doc.select("[data-react-helmet]").removeAttr("data-react-helmet");
        doc.select("#root, #app, [id^='react'], [class^='react']").forEach(element -> {
            element.removeAttr("data-reactroot");
            element.removeAttr("data-react-helmet");
        });

        doc.select("iframe[src]").forEach(iframe -> {
            iframe.removeAttr("src");
            iframe.attr("data-disabled", "true");
        });

        doc.select("link[rel='manifest']").remove();
    }

    private PlaceholderStore protectNonTranslatableElements(Element body) {
        PlaceholderStore store = new PlaceholderStore();

        List<Element> candidates = new ArrayList<>(body.select(PROTECTED_TAG_SELECTOR));
        Set<Element> protectedSet = new HashSet<>(candidates);

        int elemIndex = 0;
        for (Element el : candidates) {
            // 이미 상위 요소가 보호 대상이면 중첩 치환 생략
            if (hasProtectedAncestor(el, protectedSet)) {
                continue;
            }
            String key = String.valueOf(elemIndex++);
            store.elements.put(key, el.clone());

            Element placeholder = new Element("code");
            placeholder.attr(PLACEHOLDER_ATTR, key);
            placeholder.text("TFPH" + key);
            el.replaceWith(placeholder);
        }

        int attrIndex = 0;
        for (Element el : body.select("[src], [srcset]")) {
            String src = el.attr("src");
            if (isHeavyUriAttr(src)) {
                String key = String.valueOf(attrIndex++);
                store.srcAttrs.put(key, src);
                el.attr(SRC_PLACEHOLDER_ATTR, key);
                el.attr("src", "");
            }
            String srcset = el.attr("srcset");
            if (isHeavyUriAttr(srcset)) {
                String key = String.valueOf(attrIndex++);
                store.srcsetAttrs.put(key, srcset);
                el.attr(SRCSET_PLACEHOLDER_ATTR, key);
                el.attr("srcset", "");
            }
        }

        return store;
    }

    private boolean hasProtectedAncestor(Element el, Set<Element> protectedSet) {
        Element parent = el.parent();
        while (parent != null) {
            if (protectedSet.contains(parent)) {
                return true;
            }
            parent = parent.parent();
        }
        return false;
    }

    private boolean isHeavyUriAttr(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        String trimmed = value.trim().toLowerCase();
        return trimmed.startsWith("data:") || value.length() > HEAVY_ATTR_THRESHOLD;
    }

    private void restorePlaceholders(Element body, PlaceholderStore store) {
        for (Element ph : body.select("[" + PLACEHOLDER_ATTR + "]")) {
            String key = ph.attr(PLACEHOLDER_ATTR);
            Element original = store.elements.get(key);
            if (original != null) {
                ph.replaceWith(original);
            }
        }

        for (Element el : body.select("[" + SRC_PLACEHOLDER_ATTR + "]")) {
            String key = el.attr(SRC_PLACEHOLDER_ATTR);
            String original = store.srcAttrs.get(key);
            if (original != null) {
                el.attr("src", original);
            }
            el.removeAttr(SRC_PLACEHOLDER_ATTR);
        }

        for (Element el : body.select("[" + SRCSET_PLACEHOLDER_ATTR + "]")) {
            String key = el.attr(SRCSET_PLACEHOLDER_ATTR);
            String original = store.srcsetAttrs.get(key);
            if (original != null) {
                el.attr("srcset", original);
            }
            el.removeAttr(SRCSET_PLACEHOLDER_ATTR);
        }
    }

    private void translateBodyHtml(Element body, String targetLang, String sourceLang, String glossaryId) {
        String bodyHtml = body.html();
        int bodyBytes = utf8ByteLength(bodyHtml);

        if (bodyBytes <= MAX_CHUNK_BYTES) {
            log.info("DeepL HTML 단일 요청 전송 - {} bytes (텍스트 {}자)", bodyBytes, body.text().length());
            String translatedHtml = translationService.translateHtml(bodyHtml, targetLang, sourceLang, glossaryId);
            body.html(translatedHtml);
            return;
        }

        log.info("대용량 HTML 분할 번역 시작 - 총 {} bytes (청크 기준: {} bytes)", bodyBytes, MAX_CHUNK_BYTES);
        List<Element> targetElements = new ArrayList<>();
        List<TextNode> looseTextNodes = new ArrayList<>();
        collectChunkTargets(body, targetElements, looseTextNodes);

        // 1. 블록 요소들을 40KB / 최대 50개 배치로 묶어 DeepL HTML 배치 번역
        translateElementBatches(targetElements, targetLang, sourceLang, glossaryId);

        // 2. 컨테이너에 직접 속한 단독 텍스트 노드가 있으면 별도 번역
        if (!looseTextNodes.isEmpty()) {
            List<String> texts = new ArrayList<>(looseTextNodes.size());
            for (TextNode tn : looseTextNodes) {
                texts.add(tn.getWholeText());
            }
            List<String> translatedTexts = translationService.translateBatch(texts, targetLang, sourceLang, glossaryId);
            for (int i = 0; i < looseTextNodes.size() && i < translatedTexts.size(); i++) {
                looseTextNodes.get(i).text(translatedTexts.get(i));
            }
        }
    }

    private void collectChunkTargets(Element container, List<Element> targetElements, List<TextNode> looseTextNodes) {
        for (Node child : container.childNodes()) {
            if (child instanceof TextNode) {
                TextNode tn = (TextNode) child;
                if (!tn.getWholeText().trim().isEmpty()) {
                    looseTextNodes.add(tn);
                }
            } else if (child instanceof Element) {
                Element el = (Element) child;
                if (el.hasAttr(PLACEHOLDER_ATTR)) {
                    continue;
                }
                if (!hasTranslatableContent(el)) {
                    continue;
                }

                int innerBytes = utf8ByteLength(el.html());
                if (innerBytes <= MAX_CHUNK_BYTES) {
                    targetElements.add(el);
                } else if (el.children().isEmpty()) {
                    // 단일 리프 요소가 40KB를 초과하는 극단적 케이스: 내부 텍스트 노드를 개별 번역 대상으로 수집
                    for (Node leafChild : el.childNodes()) {
                        if (leafChild instanceof TextNode && !((TextNode) leafChild).getWholeText().trim().isEmpty()) {
                            looseTextNodes.add((TextNode) leafChild);
                        }
                    }
                } else {
                    collectChunkTargets(el, targetElements, looseTextNodes);
                }
            }
        }
    }

    private boolean hasTranslatableContent(Element el) {
        // 플레이스홀더 텍스트("TFPH0")만 있는 경우는 번역 대상에서 제외
        Element clone = el.clone();
        clone.select("[" + PLACEHOLDER_ATTR + "]").remove();
        return !clone.text().trim().isEmpty();
    }

    private void translateElementBatches(
            List<Element> elements,
            String targetLang,
            String sourceLang,
            String glossaryId) {

        List<Element> batchElements = new ArrayList<>();
        List<String> batchHtmls = new ArrayList<>();
        int currentBytes = 0;
        int batchNumber = 0;

        for (Element el : elements) {
            String innerHtml = el.html();
            int itemBytes = utf8ByteLength(innerHtml);

            if (!batchElements.isEmpty()
                    && (currentBytes + itemBytes > MAX_CHUNK_BYTES || batchElements.size() >= MAX_BATCH_ITEMS)) {
                batchNumber++;
                executeElementBatch(batchElements, batchHtmls, targetLang, sourceLang, glossaryId, batchNumber, currentBytes);
                batchElements.clear();
                batchHtmls.clear();
                currentBytes = 0;
            }

            batchElements.add(el);
            batchHtmls.add(innerHtml);
            currentBytes += itemBytes;
        }

        if (!batchElements.isEmpty()) {
            batchNumber++;
            executeElementBatch(batchElements, batchHtmls, targetLang, sourceLang, glossaryId, batchNumber, currentBytes);
        }
    }

    private void executeElementBatch(
            List<Element> batchElements,
            List<String> batchHtmls,
            String targetLang,
            String sourceLang,
            String glossaryId,
            int batchNumber,
            int totalBytes) {

        log.info("DeepL HTML 배치 #{} 전송 - 요소 {}개, {} bytes", batchNumber, batchElements.size(), totalBytes);
        List<String> translatedList = translationService.translateHtmlBatch(batchHtmls, targetLang, sourceLang, glossaryId);

        for (int i = 0; i < batchElements.size() && i < translatedList.size(); i++) {
            batchElements.get(i).html(translatedList.get(i));
        }
    }

    private void applyKoreanPlainStyleToBody(Element body) {
        body.traverse(new NodeVisitor() {
            @Override
            public void head(Node node, int depth) {
                if (!(node instanceof TextNode)) {
                    return;
                }
                TextNode textNode = (TextNode) node;
                if (isInsideSkippedTag(textNode)) {
                    return;
                }
                String wholeText = textNode.getWholeText();
                if (wholeText.trim().isEmpty()) {
                    return;
                }
                String styled = koreanStylePostProcessor.toPlainStyle(wholeText);
                if (!styled.equals(wholeText)) {
                    textNode.text(styled);
                }
            }

            @Override
            public void tail(Node node, int depth) {
                // no-op
            }
        });
    }

    private boolean isInsideSkippedTag(TextNode textNode) {
        Node parent = textNode.parent();
        while (parent instanceof Element) {
            Element el = (Element) parent;
            if (el.hasAttr(PLACEHOLDER_ATTR) || SKIP_STYLE_TAGS.contains(el.tagName().toLowerCase())) {
                return true;
            }
            parent = el.parent();
        }
        return false;
    }

    private int utf8ByteLength(String value) {
        return value == null ? 0 : value.getBytes(StandardCharsets.UTF_8).length;
    }

    private static class PlaceholderStore {
        final Map<String, Element> elements = new HashMap<>();
        final Map<String, String> srcAttrs = new HashMap<>();
        final Map<String, String> srcsetAttrs = new HashMap<>();
    }
}
