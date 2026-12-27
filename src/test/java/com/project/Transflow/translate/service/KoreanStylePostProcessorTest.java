package com.project.Transflow.translate.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class KoreanStylePostProcessorTest {

    private KoreanStylePostProcessor processor;

    @BeforeEach
    void setUp() {
        processor = new KoreanStylePostProcessor();
    }

    @Test
    void distinguishesHaAdjectivesFromHaVerbs() {
        String input = "이 발견은 매우 중요합니다. 또한 연구가 가능합니다. 과학자들은 이를 연구합니다. 계획을 추진합니다.";
        String expected = "이 발견은 매우 중요하다. 또한 연구가 가능하다. 과학자들은 이를 연구한다. 계획을 추진한다.";
        assertEquals(expected, processor.toPlainStyle(input));
    }

    @Test
    void convertsPastTenseAndSsSeumnidaUniformly() {
        String input = "화석이 캐나다에서 발견되었습니다. 그는 이렇게 말했습니다. 증거가 있습니다. 예외는 없습니다. 곧 밝혀지겠습니다.";
        String expected = "화석이 캐나다에서 발견되었다. 그는 이렇게 말했다. 증거가 있다. 예외는 없다. 곧 밝혀지겠다.";
        assertEquals(expected, processor.toPlainStyle(input));
    }

    @Test
    void handlesImnidaVerbsWithoutCorruptingIntoCopula() {
        String input = "별이 밝게 보입니다. 이 모델은 사실입니다. 그것은 우연이 아닙니다. 물체가 빠르게 움직입니다.";
        String expected = "별이 밝게 보인다. 이 모델은 사실이다. 그것은 우연이 아니다. 물체가 빠르게 움직인다.";
        assertEquals(expected, processor.toPlainStyle(input));
    }

    @Test
    void convertsCommonVerbsAdjectivesAndNegations() {
        String input = "결과는 명확한 설계를 보여줍니다. 이 구조는 매우 흥미롭습니다. 두 모델은 다릅니다. " +
                "이 가설은 타당하지 않습니다. 화석 기록은 이를 지지하지 않습니다. 차이가 엄청납니다. 현상이 나타납니다.";
        String expected = "결과는 명확한 설계를 보여준다. 이 구조는 매우 흥미롭다. 두 모델은 다르다. " +
                "이 가설은 타당하지 않다. 화석 기록은 이를 지지하지 않는다. 차이가 엄청나다. 현상이 나타난다.";
        assertEquals(expected, processor.toPlainStyle(input));
    }

    @Test
    void doesNotCorruptMidWordEndings() {
        String input = "이것은 사실입니다만, 추가 연구가 필요합니다.";
        String expected = "이것은 사실입니다만, 추가 연구가 필요하다.";
        assertEquals(expected, processor.toPlainStyle(input));
    }

    @Test
    void handlesSingleSyllableAdjectivesWithoutBreakingCompoundVerbs() {
        String input = "신호가 강합니다. 시스템을 보강합니다. 내용이 요약합니다. 바람이 약합니다.";
        String expected = "신호가 강하다. 시스템을 보강한다. 내용이 요약한다. 바람이 약하다.";
        assertEquals(expected, processor.toPlainStyle(input));
    }
}
