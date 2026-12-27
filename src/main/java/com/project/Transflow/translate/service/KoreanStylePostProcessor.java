package com.project.Transflow.translate.service;

import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Component
public class KoreanStylePostProcessor {

    private static final Pattern KOREAN_CHAR_PATTERN = Pattern.compile("[가-힣]");

    /**
     * 문장/절 종결 경계: 문자열 끝 또는 구두점·닫는 따옴표/괄호·공백 직전
     * ("~합니다만", "~입니다만"처럼 어절 중간에 오는 경우는 건드리지 않음)
     */
    private static final String BOUNDARY = "(?=$|[\\s.!?…,;:'\"”’)\\]}])";

    /**
     * 받침 ㅆ + 습니다 (과거형 -았/었/였/했/됐/졌/났/왔/갔습니다, 추측 -겠습니다, 있습니다/없습니다 등)
     * 한글 음절의 종성 인덱스 20 = ㅆ
     */
    private static final Pattern SS_SEUMNIDA_PATTERN = Pattern.compile("([가-힣])습니다" + BOUNDARY);

    /**
     * 형용사 "~합니다" → "~하다" (단순 치환 시 "중요한다", "가능한다" 같은 비문이 생기는 문제 방지)
     */
    private static final List<String> HA_ADJECTIVE_STEMS = List.of(
            "불가능", "가능", "중요", "필요", "유사", "비슷", "복잡", "단순", "간단",
            "불확실", "확실", "분명", "명백", "명확", "명료", "뚜렷",
            "불충분", "충분", "부족", "풍부", "풍성", "넉넉", "가득",
            "부적절", "적절", "적합", "부적당", "적당", "타당", "합당", "당연", "정당", "부당",
            "부정확", "정확", "정교", "정밀", "치밀", "완벽", "불완전", "완전",
            "다양", "동일", "유일", "독특", "특별", "특이", "평범", "희귀", "미미",
            "강력", "거대", "방대", "막대", "미세", "광범위", "상당", "극심", "심각",
            "신속", "급격", "완만", "불안정", "안정", "안전", "위험", "취약", "견고", "단단", "튼튼", "탄탄",
            "유용", "유익", "무익", "유효", "무효", "소중", "귀중", "유리", "불리", "유해", "무해",
            "유명", "익숙", "생소", "친숙", "밀접", "긴밀", "무관", "불가피",
            "훌륭", "우수", "탁월", "위대", "거룩", "신비", "이상", "기이", "모호", "애매",
            "유연", "민감", "둔감", "엄격", "관대", "겸손", "솔직", "정직", "진실", "진지", "신중", "심오",
            "편리", "불편", "편안", "평온", "행복", "불행", "비참", "참담", "무례",
            "공정", "불공정", "평등", "불평등", "대등", "동등", "우월", "열등",
            "순수", "충실", "성실", "확고", "분주", "조용", "고요", "은밀",
            "간결", "상세", "자세", "꼼꼼", "생생", "선명", "희미", "흐릿",
            "건강", "깨끗", "신선", "따뜻", "건조", "온화", "혹독", "비옥", "척박", "황량", "공허",
            "가난", "부유", "유력", "무력",
            // 1음절 형용사 어간 (앞에 한글이 없는 단독 어절일 때만 매칭)
            "강", "약", "급", "흔", "귀", "선", "악", "심", "진", "순", "착", "습", "험",
            // 보조 형용사
            "만", "듯", "법", "뻔"
    );

    private static final Pattern HA_ADJECTIVE_PATTERN = Pattern.compile(
            "(?<![가-힣])(" +
                    HA_ADJECTIVE_STEMS.stream()
                            .distinct()
                            .sorted(Comparator.comparingInt(String::length).reversed())
                            .map(Pattern::quote)
                            .collect(Collectors.joining("|")) +
                    ")합니다" + BOUNDARY
    );

    /**
     * 형용사 어간 + 지 않습니다 → ~지 않다
     */
    private static final Pattern ADJECTIVE_NEGATION_PATTERN = Pattern.compile(
            "(?<![가-힣])(" +
                    "좋|크|작|많|적|높|낮|쉽|어렵|같|다르|길|짧|멀|가깝|밝|어둡|깊|넓|좁|무겁|가볍|뜨겁|차갑|빠르|느리|옳|나쁘|" +
                    "(?:" + HA_ADJECTIVE_STEMS.stream()
                            .distinct()
                            .sorted(Comparator.comparingInt(String::length).reversed())
                            .map(Pattern::quote)
                            .collect(Collectors.joining("|")) + ")하|" +
                    "[가-힣]+롭|[가-힣]+스럽" +
                    ")지\\s+않습니다" + BOUNDARY
    );

    private static final Pattern VERB_NEGATION_PATTERN = Pattern.compile("않습니다" + BOUNDARY);

    /**
     * -롭습니다 / -스럽습니다 / -렵습니다 / -럽습니다 → -롭다 / -스럽다 / -렵다 / -럽다
     */
    private static final Pattern B_ADJ_SUFFIX_PATTERN = Pattern.compile("([가-힣])(롭|스럽|렵|럽)습니다" + BOUNDARY);

    /**
     * 자주 등장하는 형용사/지정사/동사의 합쇼체 종결어미 매핑 (긴 패턴 우선)
     */
    private static final Map<Pattern, String> DIRECT_ENDINGS = new LinkedHashMap<>();

    static {
        // 지정사보다 먼저 처리해야 하는 "-입니다" 동사들 ("보입니다"가 "입니다"에 걸려 "보이다"가 되지 않도록)
        putExact("보입니다", "보인다");
        putExact("쓰입니다", "쓰인다");
        putExact("놓입니다", "놓인다");
        putExact("쌓입니다", "쌓인다");
        putExact("움직입니다", "움직인다");
        putExact("높입니다", "높인다");
        putExact("줄입니다", "줄인다");
        putExact("붙입니다", "붙인다");

        // 지정사
        putExact("아닙니다", "아니다");
        putExact("입니다", "이다");

        // "-납니다/-칩니다" 동사보다 먼저 처리해야 하는 형용사
        putExact("엄청납니다", "엄청나다");
        putExact("뛰어납니다", "뛰어나다");
        putExact("지나칩니다", "지나치다");

        // 동사 ~합니다 (형용사 ~합니다는 위 HA_ADJECTIVE_PATTERN에서 먼저 처리됨)
        putExact("합니다", "한다");

        // 자주 쓰이는 형용사 -습니다/-ㅂ니다
        putExact("없습니다", "없다");
        putExact("어렵습니다", "어렵다");
        putExact("쉽습니다", "쉽다");
        putExact("아름답습니다", "아름답다");
        putExact("놀랍습니다", "놀랍다");
        putExact("안타깝습니다", "안타깝다");
        putExact("가깝습니다", "가깝다");
        putExact("무겁습니다", "무겁다");
        putExact("가볍습니다", "가볍다");
        putExact("뜨겁습니다", "뜨겁다");
        putExact("차갑습니다", "차갑다");
        putExact("어둡습니다", "어둡다");
        putExact("밝습니다", "밝다");
        putExact("짧습니다", "짧다");
        putExact("넓습니다", "넓다");
        putExact("좁습니다", "좁다");
        putExact("깊습니다", "깊다");
        putExact("높습니다", "높다");
        putExact("낮습니다", "낮다");
        putExact("많습니다", "많다");
        putExact("적습니다", "적다");
        putExact("작습니다", "작다");
        putExact("같습니다", "같다");
        putExact("좋습니다", "좋다");
        putExact("옳습니다", "옳다");
        putExact("맞습니다", "맞다");
        putExact("다릅니다", "다르다");
        putExact("빠릅니다", "빠르다");
        putExact("느립니다", "느리다");
        putExact("나쁩니다", "나쁘다");
        putExact("드뭅니다", "드물다");
        putExact("멉니다", "멀다");
        putWordOnly("큽니다", "크다");
        putWordOnly("깁니다", "길다");

        // 자주 쓰이는 동사 -ㅂ니다 (모음/ㄹ 어간)
        putExact("됩니다", "된다");
        putExact("줍니다", "준다");
        putExact("봅니다", "본다");
        putExact("갑니다", "간다");
        putExact("옵니다", "온다");
        putExact("냅니다", "낸다");
        putExact("집니다", "진다");
        putExact("납니다", "난다");
        putExact("칩니다", "친다");
        putExact("킵니다", "킨다");
        putExact("나뉩니다", "나뉜다");
        putExact("바뀝니다", "바뀐다");
        putExact("생깁니다", "생긴다");
        putExact("남깁니다", "남긴다");
        putExact("느낍니다", "느낀다");
        putExact("여깁니다", "여긴다");
        putExact("지닙니다", "지닌다");
        putExact("이룹니다", "이룬다");
        putExact("다룹니다", "다룬다");
        putExact("바랍니다", "바란다");
        putExact("자랍니다", "자란다");
        putExact("따릅니다", "따른다");
        putExact("부릅니다", "부른다");
        putExact("모릅니다", "모른다");
        putExact("이릅니다", "이른다");
        putExact("흐릅니다", "흐른다");
        putExact("오릅니다", "오른다");
        putExact("기릅니다", "기른다");
        putExact("만듭니다", "만든다");
        putExact("이끕니다", "이끈다");
        putExact("열립니다", "열린다");
        putExact("불립니다", "불린다");
        putExact("걸립니다", "걸린다");
        putExact("알립니다", "알린다");
        putExact("올립니다", "올린다");
        putExact("내립니다", "내린다");
        putExact("들립니다", "들린다");
        putExact("달립니다", "달린다");
        putExact("돌립니다", "돌린다");
        putExact("살립니다", "살린다");
        putExact("풀립니다", "풀린다");
        putExact("밀립니다", "밀린다");
        putWordOnly("압니다", "안다");
        putWordOnly("듭니다", "든다");
        putWordOnly("삽니다", "산다");
        putWordOnly("팝니다", "판다");
        putWordOnly("엽니다", "연다");
        putWordOnly("씁니다", "쓴다");
        putWordOnly("뜹니다", "뜬다");
        putWordOnly("끕니다", "끈다");

        // 자주 쓰이는 동사 -습니다 (자음 어간)
        putExact("받습니다", "받는다");
        putExact("얻습니다", "얻는다");
        putExact("믿습니다", "믿는다");
        putExact("찾습니다", "찾는다");
        putExact("읽습니다", "읽는다");
        putExact("먹습니다", "먹는다");
        putExact("남습니다", "남는다");
        putExact("담습니다", "담는다");
        putExact("삼습니다", "삼는다");
        putExact("맺습니다", "맺는다");
        putExact("갖습니다", "갖는다");
        putExact("묻습니다", "묻는다");
        putExact("듣습니다", "듣는다");
        putExact("걷습니다", "걷는다");
        putExact("돕습니다", "돕는다");
        putExact("잡습니다", "잡는다");
        putExact("뽑습니다", "뽑는다");
        putExact("접습니다", "접는다");
        putExact("덮습니다", "덮는다");
        putExact("놓습니다", "놓는다");
        putExact("넣습니다", "넣는다");
        putExact("쌓습니다", "쌓는다");
        putExact("낳습니다", "낳는다");
        putExact("죽습니다", "죽는다");
        putExact("막습니다", "막는다");
        putExact("겪습니다", "겪는다");
        putExact("묶습니다", "묶는다");
        putExact("썩습니다", "썩는다");
        putExact("찍습니다", "찍는다");
        putExact("뻗습니다", "뻗는다");
        putExact("짓습니다", "짓는다");
        putExact("잇습니다", "잇는다");
    }

    private static void putExact(String source, String target) {
        DIRECT_ENDINGS.put(Pattern.compile(Pattern.quote(source) + BOUNDARY), target);
    }

    private static void putWordOnly(String source, String target) {
        DIRECT_ENDINGS.put(Pattern.compile("(?<![가-힣])" + Pattern.quote(source) + BOUNDARY), target);
    }

    /**
     * 한국어 번역 결과를 자연스러운 평어체(해라체/이다체)로 보정합니다.
     * - 문장/절 경계에서만 치환하여 어절 중간 오변환("~합니다만" 등) 방지
     * - 형용사 "~합니다"는 "~하다"로, 동사 "~합니다"는 "~한다"로 구분 변환
     * - 받침 ㅆ + 습니다(과거형, -겠습니다, 있습니다/없습니다)를 일괄 변환
     */
    public String toPlainStyle(String text) {
        if (text == null || text.isBlank()) {
            return text;
        }
        if (!KOREAN_CHAR_PATTERN.matcher(text).find()) {
            return text;
        }

        String result = text;

        // 1. 받침 ㅆ + 습니다 (발견되었습니다 → 발견되었다, 했습니다 → 했다, 있습니다 → 있다 등)
        result = replaceSsSeumnida(result);

        // 2. 형용사 "~합니다" → "~하다" (동사 "~합니다 → ~한다"보다 먼저 처리)
        result = HA_ADJECTIVE_PATTERN.matcher(result).replaceAll("$1하다");

        // 3. "-롭습니다 / -스럽습니다 / -렵습니다 / -럽습니다" → "-롭다 / -스럽다 / -렵다 / -럽다"
        result = B_ADJ_SUFFIX_PATTERN.matcher(result).replaceAll("$1$2다");

        // 4. 부정 "~지 않습니다" (형용사 부정 vs 동사 부정 구분)
        result = ADJECTIVE_NEGATION_PATTERN.matcher(result).replaceAll("$1지 않다");
        result = VERB_NEGATION_PATTERN.matcher(result).replaceAll("않는다");

        // 5. 기타 지정사·형용사·동사 합쇼체 종결어미 치환
        for (Map.Entry<Pattern, String> entry : DIRECT_ENDINGS.entrySet()) {
            result = entry.getKey().matcher(result).replaceAll(entry.getValue());
        }

        return result;
    }

    private String replaceSsSeumnida(String input) {
        Matcher matcher = SS_SEUMNIDA_PATTERN.matcher(input);
        StringBuffer sb = new StringBuffer();
        boolean changed = false;
        while (matcher.find()) {
            char prevChar = matcher.group(1).charAt(0);
            if (hasSsFinalConsonant(prevChar)) {
                matcher.appendReplacement(sb, Matcher.quoteReplacement(prevChar + "다"));
                changed = true;
            }
        }
        if (!changed) {
            return input;
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private boolean hasSsFinalConsonant(char ch) {
        if (ch < 0xAC00 || ch > 0xD7A3) {
            return false;
        }
        int jongseong = (ch - 0xAC00) % 28;
        return jongseong == 20; // ㅆ 받침
    }
}
