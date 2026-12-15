package com.zm.kilacraftAI.service.mod;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ModProtocol 单元测试——信封结构与能力位序列化。
 *
 * @author Zm_Mmm
 * @since 2026-08-10
 */
class ModProtocolTest {

    @Test
    @DisplayName("信封结构：v/type/ts/payload")
    void envelopeStructure() {
        JsonObject payload = new JsonObject();
        payload.addProperty("stage", "skill");
        JsonObject env = ModProtocol.envelope(ModProtocol.TYPE_STAGE_PUSH, payload);
        assertEquals(ModProtocol.PROTO_VERSION, env.get("v").getAsInt());
        assertEquals(ModProtocol.TYPE_STAGE_PUSH, env.get("type").getAsString());
        assertTrue(env.has("ts"));
        assertEquals("skill", env.getAsJsonObject("payload").get("stage").getAsString());
    }

    @Test
    @DisplayName("envelope 允许 null payload（构造空对象）")
    void envelopeNullPayload() {
        JsonObject env = ModProtocol.envelope(ModProtocol.TYPE_OPEN_UI, null);
        assertNotNull(env.getAsJsonObject("payload"));
        assertTrue(env.getAsJsonObject("payload").size() == 0);
    }

    @Test
    @DisplayName("helloCapabilities 含三个能力位字段")
    void helloCapabilities() {
        JsonObject caps = ModProtocol.helloCapabilities(true, false, true);
        assertTrue(caps.get("webSearch").getAsBoolean());
        assertFalse(caps.get("deepThinking").getAsBoolean());
        assertTrue(caps.get("shareEnabled").getAsBoolean());
    }

    @Test
    @DisplayName("协议版本常量一致（客户端握手依赖）")
    void protocolVersionConsistency() {
        assertEquals(1, ModProtocol.PROTO_VERSION);
        assertEquals(1, ModProtocol.MIN_PROTO_VERSION);
    }

    @Test
    @DisplayName("协议 v2：STATUS / SKILL_PROGRESS 已移除，STAGE_PUSH 在位")
    void protocolV2MessageSet() throws Exception {
        assertNull(reflect("TYPE_STATUS"));
        assertNull(reflect("TYPE_SKILL_PROGRESS"));
        assertEquals("STAGE_PUSH", reflect("TYPE_STAGE_PUSH"));
    }

    private static Object reflect(String field) throws Exception {
        try {
            return ModProtocol.class.getDeclaredField(field).get(null);
        } catch (NoSuchFieldException e) {
            return null;
        }
    }
}
