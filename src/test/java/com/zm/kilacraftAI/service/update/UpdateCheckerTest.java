package com.zm.kilacraftAI.service.update;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link UpdateChecker#isNewerVersion} 版本比较单元测试（纯静态逻辑，/kila about 依赖）。
 *
 * <p>模拟服主从 2.1.2 升级到各种远端版本时的判定：相等、补丁更新、主/次版本跨越、
 * v 前缀、不等长版本号、非数字后缀等。</p>
 */
class UpdateCheckerTest {

    @Test
    @DisplayName("相同版本 → false")
    void sameVersion() {
        assertFalse(UpdateChecker.isNewerVersion("2.1.2", "2.1.2"));
    }

    @Test
    @DisplayName("补丁版本更新 → true")
    void newerPatch() {
        assertTrue(UpdateChecker.isNewerVersion("2.1.2", "2.1.3"));
    }

    @Test
    @DisplayName("补丁版本更旧 → false")
    void olderPatch() {
        assertFalse(UpdateChecker.isNewerVersion("2.1.3", "2.1.2"));
    }

    @Test
    @DisplayName("次版本跨越 → true")
    void newerMinor() {
        assertTrue(UpdateChecker.isNewerVersion("2.1.9", "2.2.0"));
    }

    @Test
    @DisplayName("主版本跨越 → true")
    void newerMajor() {
        assertTrue(UpdateChecker.isNewerVersion("2.9.9", "3.0.0"));
    }

    @Test
    @DisplayName("v 前缀剥离后比较 → true")
    void vPrefixStripped() {
        assertTrue(UpdateChecker.isNewerVersion("v2.1.2", "v2.1.3"));
    }

    @Test
    @DisplayName("远端版本段更多（缺失段视为 0）→ true")
    void remoteMoreSegments() {
        assertTrue(UpdateChecker.isNewerVersion("2.1", "2.1.1"));
    }

    @Test
    @DisplayName("远端版本段更少 → false")
    void remoteFewerSegments() {
        assertFalse(UpdateChecker.isNewerVersion("2.1.1", "2.1"));
    }

    @Test
    @DisplayName("非数字后缀仅取数字前缀（2.1.2 vs 2.1.2b）→ false")
    void nonNumericSuffixParsedAsPrefix() {
        assertFalse(UpdateChecker.isNewerVersion("2.1.2", "2.1.2b"));
    }

    @Test
    @DisplayName("SNAPSHOT 后缀仅取数字前缀 → 与同版本等同")
    void snapshotSuffix() {
        assertFalse(UpdateChecker.isNewerVersion("2.1.2-SNAPSHOT", "2.1.2"));
        assertTrue(UpdateChecker.isNewerVersion("2.1.2-SNAPSHOT", "2.1.3"));
    }
}
