package ir.hamyar.assistant;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class OpenCodeProviderTest {

    @Test
    public void recognizesOpenCodeConsoleAndGoPresets() {
        assertEquals(AppPrefs.PRESET_OPENCODE,
                AppPrefs.presetForBaseUrl(AppPrefs.BASE_OPENCODE));
        assertEquals(AppPrefs.PRESET_OPENCODE,
                AppPrefs.presetForBaseUrl("https://opencode.ai/zen/v1/"));
        assertEquals(AppPrefs.PRESET_OPENCODE_GO,
                AppPrefs.presetForBaseUrl(AppPrefs.BASE_OPENCODE_GO));
        assertEquals(AppPrefs.PRESET_OPENCODE_GO,
                AppPrefs.presetForBaseUrl("https://opencode.ai/zen/go/v1"));
        assertEquals(AppPrefs.BASE_OPENCODE, AppPrefs.baseUrlForPreset(AppPrefs.PRESET_OPENCODE));
        assertEquals(AppPrefs.BASE_OPENCODE_GO, AppPrefs.baseUrlForPreset(AppPrefs.PRESET_OPENCODE_GO));
        assertEquals("deepseek-v4.1-flash", AppPrefs.OPENCODE_CHAT_MODEL);
        assertTrue(AppPrefs.isOpenCodePreset(AppPrefs.PRESET_OPENCODE));
        assertTrue(AppPrefs.isOpenCodePreset(AppPrefs.PRESET_OPENCODE_GO));
        assertFalse(AppPrefs.isOpenCodePreset(AppPrefs.PRESET_AVALAI));
    }

    @Test
    public void detectsOpenCodeBasesAndGoRoute() {
        assertTrue(AiClient.isOpenCodeBase(AppPrefs.BASE_OPENCODE));
        assertTrue(AiClient.isOpenCodeBase("https://opencode.ai/zen/v1"));
        assertTrue(AiClient.isOpenCodeBase(AppPrefs.BASE_OPENCODE_GO));
        assertFalse(AiClient.isOpenCodeGoBase(AppPrefs.BASE_OPENCODE));
        assertTrue(AiClient.isOpenCodeGoBase(AppPrefs.BASE_OPENCODE_GO));
        assertTrue(AiClient.isOpenCodeGoBase("https://opencode.ai/zen/go/v1"));
        assertFalse(AiClient.isOpenCodeBase(AppPrefs.BASE_AVALAI));
        assertFalse(AiClient.isOpenCodeBase("https://example.com/v1"));
    }

    @Test
    public void normalizesOpenCodeEndpointSuffixes() {
        assertEquals(AppPrefs.BASE_OPENCODE,
                AiClient.normalizeBaseUrl(AppPrefs.BASE_OPENCODE + "/chat/completions"));
        assertEquals(AppPrefs.BASE_OPENCODE_GO,
                AiClient.normalizeBaseUrl(AppPrefs.BASE_OPENCODE_GO + "/chat/completions"));
    }

    @Test
    public void openCodeGeminiTtsUsesWavOutput() {
        assertEquals(".wav", AiClient.speechFileExtension(AppPrefs.BASE_OPENCODE, "gemini-3.8-flash-tts"));
        assertEquals(".wav", AiClient.speechFileExtension(AppPrefs.BASE_OPENCODE_GO, "gemini-3.8-flash-tts"));
        assertEquals(".mp3", AiClient.speechFileExtension(AppPrefs.BASE_OPENCODE, "kokoro-82m"));
        assertEquals(".mp3", AiClient.speechFileExtension(AppPrefs.BASE_AVALAI, "gemini-3.8-flash-tts"));
    }
}
