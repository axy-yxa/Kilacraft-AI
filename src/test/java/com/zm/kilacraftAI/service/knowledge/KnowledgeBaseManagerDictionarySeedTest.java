package com.zm.kilacraftAI.service.knowledge;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 语料播种词典测试（Plan A 主线③）。
 *
 * <p>测试 {@link KnowledgeBaseManager#extractDictionaryCandidates(java.util.Collection)} 静态纯函数，
 * 不依赖插件实例。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-20
 */
class KnowledgeBaseManagerDictionarySeedTest {

    @Test @DisplayName("抽出斜杠命令 + 连字符/下划线标识符；普通英文不收") void extractCandidates() {
        String corpus = "## 相关命令\n"
                + "- /back —— 返回死亡点\n"
                + "- /spawn —— 回主城\n"
                + "用 mob-farm 刷怪，买 bge-reranker-v2\n"
                + "普通英文 diamond 不收";
        Set<String> candidates = KnowledgeBaseManager.extractDictionaryCandidates(List.of(corpus));

        assertTrue(candidates.contains("back"), "抽出斜杠命令 back");
        assertTrue(candidates.contains("spawn"), "抽出斜杠命令 spawn");
        assertTrue(candidates.contains("mob-farm"), "抽出连字符标识符 mob-farm");
        assertTrue(candidates.contains("bge-reranker-v2"), "抽出多段标识符 bge-reranker-v2");
        assertFalse(candidates.contains("diamond"), "普通英文（无 -/_）不收，避免字典膨胀");
    }

    @Test @DisplayName("多文件合并 + 去重") void multiContentDedup() {
        Set<String> candidates = KnowledgeBaseManager.extractDictionaryCandidates(
                List.of("/back 命令", "/back 重复", "/home 命令"));
        assertTrue(candidates.contains("back"));
        assertTrue(candidates.contains("home"));
        assertEquals(2, candidates.size(), "back 跨文件去重");
    }

    @Test @DisplayName("null / 空 / 纯中文 安全返回空集") void emptySafe() {
        assertTrue(KnowledgeBaseManager.extractDictionaryCandidates(null).isEmpty());
        assertTrue(KnowledgeBaseManager.extractDictionaryCandidates(List.of()).isEmpty());
        assertTrue(KnowledgeBaseManager.extractDictionaryCandidates(List.of("无命令的纯中文内容")).isEmpty());
    }

    @Test @DisplayName("命令名小写化") void lowercased() {
        Set<String> candidates = KnowledgeBaseManager.extractDictionaryCandidates(List.of("/Back 和 /SPAWN"));
        assertTrue(candidates.contains("back"));
        assertTrue(candidates.contains("spawn"));
    }

    // ========== buildDictionaryWordsWithCorpus 合并逻辑（通过静态方法验证） ==========

    @Test @DisplayName("buildDictionaryWordsWithCorpus 等效合并：基础词 + 语料候选词")
    void mergeBaseWordsAndCorpus() {
        // buildDictionaryWordsWithCorpus 内部是 baseWords + extractDictionaryCandidates() 的合并
        // 通过静态方法等价验证合并逻辑
        List<String> baseWords = List.of("圈地", "领地", "附魔");
        Set<String> corpusCandidates = KnowledgeBaseManager.extractDictionaryCandidates(
                List.of("/back 命令\n/spawn 回城\nmob-farm 刷怪"));
        List<String> merged = new java.util.ArrayList<>(baseWords);
        merged.addAll(corpusCandidates);

        assertTrue(merged.contains("圈地"), "基础词保留");
        assertTrue(merged.contains("back"), "语料候选词 back 被合并");
        assertTrue(merged.contains("spawn"), "语料候选词 spawn 被合并");
        assertTrue(merged.contains("mob-farm"), "语料候选词 mob-farm 被合并");
        assertTrue(merged.size() >= 6, "基础3 + 语料3 = 至少6个");
    }

    @Test @DisplayName("extractDictionaryCandidates：正则不匹配汉字数字混合标识符")
    void noChineseIdentifiers() {
        // 正则 CORPUS_IDENTIFIER_PATTERN 要求以英文字母开头，汉字数字混合不收
        Set<String> candidates = KnowledgeBaseManager.extractDictionaryCandidates(
                List.of("物品A1 和 道具B2"));
        assertFalse(candidates.contains("物品a1"), "非英文开头的标识符不收");
        assertFalse(candidates.contains("道具b2"), "非英文开头的标识符不收");
    }

    @Test @DisplayName("extractDictionaryCandidates：含下划线数字的标识符")
    void identifierWithNumbers() {
        Set<String> candidates = KnowledgeBaseManager.extractDictionaryCandidates(
                List.of("使用 bge-reranker-v2 或 all-MiniLM-L6-v2 模型"));
        assertTrue(candidates.contains("bge-reranker-v2"));
        assertTrue(candidates.contains("all-minilm-l6-v2"), "多段标识符转小写");
    }

    @Test @DisplayName("extractDictionaryCandidates：斜杠命令含数字")
    void slashCommandWithNumbers() {
        Set<String> candidates = KnowledgeBaseManager.extractDictionaryCandidates(
                List.of("/kit1 和 /kit2 以及 /tpa123"));
        assertTrue(candidates.contains("kit1"));
        assertTrue(candidates.contains("kit2"));
        assertTrue(candidates.contains("tpa123"));
    }
}
