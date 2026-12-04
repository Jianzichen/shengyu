package com.tinghe.music;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

@RunWith(RobolectricTestRunner.class)
public class LxRuntimeTest {

    @Test
    public void parsesScriptRequestAddressSafely() {
        assertEquals("https://example.test/api?a=1",
                LxRuntime.scriptRequestAddress("https://example.test/api?a=1").toString());
    }

    @Test
    public void executesLxScriptInitAndUrlResolutionWithoutWebView() throws Exception {
        org.junit.Assume.assumeFalse("quickjs-android native .so runs on Android",
                System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win"));
        String script = """
            /*!
             * @name RhinoTest
             * @version 1.0.0
             */
            const { EVENT_NAMES, on, send, utils } = globalThis.lx;
            on(EVENT_NAMES.request, async ({ source, action, info }) => {
              const id = info?.musicInfo?.songmid ?? '';
              const sig = utils.crypto.md5(`${source}:${id}`);
              return `https://cdn.example.test/${sig}.flac`;
            });
            send(EVENT_NAMES.inited, {
              status: true,
              sources: {
                kw: { type: 'music', actions: ['musicUrl'], qualitys: ['128k', '320k', 'flac'] }
              }
            });
            """;

        JSONObject init = LxRuntime.run(RuntimeEnvironment.getApplication(), script, "https://example.test/source.js", null);
        assertNotNull(init.optJSONObject("sources"));
        assertNotNull(init.optJSONObject("sources").optJSONObject("kw"));

        JSONObject payload = new JSONObject()
                .put("source", "kw")
                .put("action", "musicUrl")
                .put("info", new JSONObject()
                        .put("type", "flac")
                        .put("musicInfo", new JSONObject().put("songmid", "12345")));
        JSONObject resolved = LxRuntime.run(RuntimeEnvironment.getApplication(), script, "https://example.test/source.js", payload);
        byte[] digest = java.security.MessageDigest.getInstance("MD5").digest("kw:12345".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        StringBuilder expectedHex = new StringBuilder();
        for (byte b : digest) {
            expectedHex.append(Character.forDigit((b & 0xff) >>> 4, 16)).append(Character.forDigit(b & 15, 16));
        }
        assertEquals("https://cdn.example.test/" + expectedHex + ".flac", resolved.optString("url"));
    }
}
