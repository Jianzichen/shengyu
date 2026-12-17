package com.tinghe.music;

import android.content.Context;
import android.net.Uri;
import android.util.Base64;

import com.whl.quickjs.android.QuickJSLoader;
import com.whl.quickjs.wrapper.JSCallFunction;
import com.whl.quickjs.wrapper.JSObject;
import com.whl.quickjs.wrapper.QuickJSContext;

import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * LX Music v2 script runtime powered by QuickJS (full ES2020: async/await, Promise,
 * optional chaining, nullish coalescing, spread) with zero WebView and zero @JavascriptInterface.
 */
final class LxRuntime {
    private static final int LIMIT = 512 * 1024;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static volatile boolean nativeLoaded;

    private static void ensureNativeLoaded() {
        if (!nativeLoaded) {
            synchronized (LxRuntime.class) {
                if (!nativeLoaded) {
                    QuickJSLoader.init();
                    nativeLoaded = true;
                }
            }
        }
    }

    private static final String BOOTSTRAP = """
        (function(global) {
          global.window = global;
          global.self = global;
          global.globalThis = global;
          const bridge = global.LxHost;
          const timers = [];
          let nextTimerId = 1;
          global.setTimeout = (fn, delay) => {
            const id = nextTimerId++;
            timers.push({ id, fn });
            return id;
          };
          global.clearTimeout = (id) => {
            const idx = timers.findIndex(t => t.id === id);
            if (idx >= 0) timers.splice(idx, 1);
          };
          global.atob = (s) => String(bridge.atob(String(s)));
          global.btoa = (s) => String(bridge.btoa(String(s)));
          global.TextEncoder = class TextEncoder {
            encode(str) {
              return buffer.from(String(bridge.utf8ToBase64(String(str ?? ''))), 'base64');
            }
          };
          global.TextDecoder = class TextDecoder {
            decode(bytes) {
              return String(bridge.base64ToUtf8(buffer.bufToString(bytes, 'base64')));
            }
          };
          global.console = { log(){}, warn(){}, error(){}, info(){} };

          const events = { request: 'request', inited: 'inited', updateAlert: 'updateAlert' };
          let handler = null, initialized = null, finished = false;
          function finish(value) {
            if (finished) return;
            finished = true;
            bridge.finish(JSON.stringify(value));
          }
          function extractErrorMessage(err) {
            if (err == null) return '';
            if (typeof err === 'string') return err.trim();
            if (typeof err === 'object') {
              const candidate = err.message || err.msg || err.error || err.reason || err.statusText;
              if (candidate) return String(candidate).trim();
              try {
                const dumped = JSON.stringify(err);
                if (dumped && dumped !== '{}') return dumped;
              } catch (_) {}
            }
            const raw = String(err).trim();
            return raw === '[object Object]' ? '' : raw;
          }
          function fail(err) {
            let msg = extractErrorMessage(err);
            if (msg.length > 160) msg = msg.slice(0, 160) + '…';
            finish({ error: msg ? '洛雪脚本执行失败: ' + msg : '洛雪脚本执行失败' });
          }
          function unavailable(reason) {
            const code = Number(reason && (reason.statusCode || reason.status || reason.code));
            const message = String(reason && (reason.message || reason) || '');
            if ([401, 403, 404, 410, 451].includes(code)
                || /版权|下架|会员|无音源|未找到歌曲|地区限制|song not found|copyright|no (?:music|audio) url/i.test(message)) {
              finish({ unavailable: true });
            } else {
              fail(reason);
            }
          }

          const buffer = {
            from(input, encoding) {
              if (input instanceof ArrayBuffer) return new Uint8Array(input);
              if (input instanceof Uint8Array) return new Uint8Array(input);
              if (typeof input !== 'string') return Uint8Array.from(input);
              if (encoding === 'base64') {
                const bin = global.atob(input);
                const arr = new Uint8Array(bin.length);
                for (let i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i) & 0xff;
                return arr;
              }
              if (encoding === 'hex') {
                const pairs = input.match(/../g) || [];
                const arr = new Uint8Array(pairs.length);
                for (let i = 0; i < pairs.length; i++) arr[i] = parseInt(pairs[i], 16);
                return arr;
              }
              return new global.TextEncoder().encode(input);
            },
            bufToString(bytes, encoding) {
              const view = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
              if (encoding === 'base64') {
                let str = '';
                for (let i = 0; i < view.length; i++) str += String.fromCharCode(view[i]);
                return global.btoa(str);
              }
              if (encoding === 'hex') {
                let hex = '';
                for (let i = 0; i < view.length; i++) hex += view[i].toString(16).padStart(2, '0');
                return hex;
              }
              return new global.TextDecoder().decode(view);
            },
          };

          const bytesFromHost = (value) => {
            if (value == null) throw new Error('洛雪加密接口参数无效');
            return buffer.from(String(value), 'base64');
          };
          const toBase64 = (input) => buffer.bufToString(buffer.from(input), 'base64');

          const crypto = {
            md5: (input) => String(bridge.md5(String(input))),
            str2md5: (input) => String(bridge.md5(String(input))),
            randomBytes: (size) => {
              if (!Number.isInteger(size) || size < 0 || size > 65536) throw new RangeError('随机字节长度无效');
              return bytesFromHost(bridge.randomBytes(size));
            },
            aesEncrypt: (input, mode, key, iv) =>
              bytesFromHost(bridge.aes(toBase64(input), String(mode), toBase64(key), iv ? toBase64(iv) : '')),
            rsaEncrypt: (input, key, padding) => {
              const k = typeof key === 'string' ? key : buffer.bufToString(key);
              return bytesFromHost(bridge.rsa(toBase64(input), k, String(padding ?? '')));
            },
          };

          global.lx = {
            EVENT_NAMES: events,
            env: 'mobile',
            version: '2.0.0',
            on(name, call) { if (name === events.request && typeof call === 'function') handler = call; },
            send(name, data) {
              if (name === events.inited && !initialized) {
                initialized = data;
                dispatch();
              }
            },
            request(url, options, callback) {
              if (typeof options === 'function') { callback = options; options = {}; }
              const timer = global.setTimeout(() => {
                let info;
                try { info = JSON.parse(String(bridge.request(String(url), JSON.stringify(options || {})))); }
                catch (_) { info = { error: '请求失败' }; }
                if (info.error) { callback(new Error(info.error), null, null); return; }
                let body = info.body;
                try { body = JSON.parse(body); } catch (_) {}
                info.body = body;
                info.status = info.statusCode;
                callback(null, info, body);
              }, 0);
              const cancel = () => global.clearTimeout(timer);
              cancel.abort = cancel;
              return cancel;
            },
            utils: { buffer, crypto },
          };

          let payload = null, running = false, evaluated = false;
          function dispatch() {
            if (!evaluated || !initialized || running || finished) return;
            running = true;
            const sources = initialized.sources || (initialized.info && initialized.info.sources);
            if (initialized.status === false || !sources || !handler) { fail(); return; }
            if (!payload) { finish({ sources }); return; }
            Promise.resolve().then(() => handler(payload)).then((value) => {
              if (value && typeof value === 'object'
                  && (value.success === false || value.error || Number(value.statusCode || value.code) >= 400)) {
                unavailable(value);
                return;
              }
              const url = typeof value === 'string' ? value : value && value.url;
              if (typeof url !== 'string' || !url.trim().length) finish({ unavailable: true });
              else finish({ url });
            }, unavailable);
          }

          function scriptInfo(script) {
            const info = { name: '', version: '', description: '', author: '', homepage: '', rawScript: script };
            const text = script.trimStart();
            const end = text.indexOf('*/');
            if (!text.startsWith('/*') || end === -1) return info;
            for (const line of text.slice(2, end).split(String.fromCharCode(10))) {
              let field = line.trim();
              if (field.startsWith('*')) field = field.slice(1).trimStart();
              for (const key of ['name', 'version', 'description', 'author', 'homepage']) {
                const prefix = '@' + key;
                if (field.startsWith(prefix) && (field.charCodeAt(prefix.length) === 32 || field.charCodeAt(prefix.length) === 9))
                  info[key] = field.slice(prefix.length).trim();
              }
            }
            return info;
          }

          global.__startLx = (script, inputJson) => {
            payload = inputJson ? JSON.parse(String(inputJson)) : null;
            global.lx.currentScriptInfo = Object.freeze(scriptInfo(String(script)));
            try { (0, eval)(String(script)); }
            catch (err) { fail(err); return; }
            evaluated = true;
            dispatch();
          };

          global.__hasPendingLx = () => !finished && timers.length > 0;

          global.__pumpLx = () => {
            if (finished || timers.length === 0) return false;
            const task = timers.shift();
            try {
              if (typeof task.fn === 'function') task.fn();
            } catch (err) {
              fail(err);
              return false;
            }
            return true;
          };
        })(globalThis);
        """;

    private LxRuntime() {}

    static URI mediaAddress(String candidate, String source) throws IOException {
        return networkAddress(LxSources.address(candidate), URI.create(source).getHost());
    }

    static URI scriptRequestAddress(String address) {
        try { return LxSources.address(address); }
        catch (IllegalArgumentException invalid) {
            int query = address.indexOf('?');
            if (query < 0 || address.indexOf('#') >= 0) throw invalid;
            String encoded = Uri.encode(address.substring(query + 1), "%!$&'()*+,-./:;=?@_~[]");
            return LxSources.address(address.substring(0, query + 1) + encoded);
        }
    }

    private static URI networkAddress(URI uri, String allowedLocalHost) throws IOException {
        for (InetAddress ip : InetAddress.getAllByName(uri.getHost())) {
            boolean privateAddress = ip.isSiteLocalAddress()
                    || (ip.getAddress().length == 16 && (ip.getAddress()[0] & 0xfe) == 0xfc);
            if (ip.isAnyLocalAddress() || ip.isLoopbackAddress() || ip.isLinkLocalAddress() || ip.isMulticastAddress()
                    || (privateAddress && !uri.getHost().equalsIgnoreCase(allowedLocalHost))) {
                throw new IOException("脚本请求了未配置的局域网地址");
            }
        }
        return uri;
    }

    static JSONObject run(Context context, String script, String scriptAddress, JSONObject payload) throws IOException {
        int timeoutMs = Math.min(10_000, PlaybackFallback.remainingNetworkTime());
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        HostBridge bridge = new HostBridge(URI.create(scriptAddress).getHost(), deadline);

        QuickJSContext qjs = null;
        try {
            ensureNativeLoaded();
            qjs = QuickJSContext.create();
            JSObject host = qjs.createNewJSObject();
            host.setProperty("finish", (JSCallFunction) args -> {
                bridge.finish(argStr(args, 0));
                return null;
            });
            host.setProperty("atob", (JSCallFunction) args -> bridge.atob(argStr(args, 0)));
            host.setProperty("btoa", (JSCallFunction) args -> bridge.btoa(argStr(args, 0)));
            host.setProperty("utf8ToBase64", (JSCallFunction) args -> bridge.utf8ToBase64(argStr(args, 0)));
            host.setProperty("base64ToUtf8", (JSCallFunction) args -> bridge.base64ToUtf8(argStr(args, 0)));
            host.setProperty("randomBytes", (JSCallFunction) args -> bridge.randomBytes(argInt(args, 0)));
            host.setProperty("md5", (JSCallFunction) args -> bridge.md5(argStr(args, 0)));
            host.setProperty("aes", (JSCallFunction) args -> bridge.aes(
                    argStr(args, 0), argStr(args, 1), argStr(args, 2), argStr(args, 3)));
            host.setProperty("rsa", (JSCallFunction) args -> bridge.rsa(
                    argStr(args, 0), argStr(args, 1), argStr(args, 2)));
            host.setProperty("request", (JSCallFunction) args -> bridge.request(argStr(args, 0), argStr(args, 1)));
            qjs.getGlobalObject().setProperty("LxHost", host);

            qjs.evaluate(BOOTSTRAP, "lx-bootstrap.js");
            qjs.evaluate("globalThis.__startLx(" + JSONObject.quote(script) + ","
                    + (payload == null ? "null" : JSONObject.quote(payload.toString())) + ");", "lx-run.js");
            for (int step = 0; step < 128 && bridge.result == null; step++) {
                if (System.nanoTime() > deadline || Thread.currentThread().isInterrupted()) {
                    throw new SocketTimeoutException("脚本执行超时");
                }
                Object hasPending = qjs.evaluate("globalThis.__hasPendingLx();", "lx-pending.js");
                if (!Boolean.TRUE.equals(hasPending)) break;
                qjs.evaluate("globalThis.__pumpLx();", "lx-pump.js");
            }
            if (bridge.result == null) {
                throw new SocketTimeoutException("脚本未在时限内返回结果");
            }
            JSONObject message = new JSONObject(bridge.result);
            if (message.optBoolean("unavailable")) throw new Catalog.Restricted();
            if (message.has("error")) throw new IOException(message.optString("error"));
            return message;
        } catch (Catalog.Restricted restricted) {
            throw restricted;
        } catch (IOException io) {
            throw io;
        } catch (Throwable failed) {
            throw new IOException("无法运行洛雪脚本: " + failed.getClass().getSimpleName(), failed);
        } finally {
            bridge.closed = true;
            if (qjs != null) {
                try { qjs.destroy(); } catch (Throwable ignored) {}
            }
        }
    }

    private static String argStr(Object[] args, int index) {
        if (args == null || index >= args.length || args[index] == null) return "";
        return String.valueOf(args[index]);
    }

    private static int argInt(Object[] args, int index) {
        if (args == null || index >= args.length || args[index] == null) return 0;
        if (args[index] instanceof Number n) return n.intValue();
        try { return Integer.parseInt(String.valueOf(args[index])); }
        catch (NumberFormatException ignored) { return 0; }
    }

    private static final class HostBridge {
        private final String allowedLocalHost;
        private final long deadline;
        volatile String result;
        volatile boolean closed;
        private int requests;

        HostBridge(String allowedLocalHost, long deadline) {
            this.allowedLocalHost = allowedLocalHost;
            this.deadline = deadline;
        }

        void finish(String value) {
            if (!closed && value != null && value.length() <= 32_768 && result == null) {
                result = value;
            }
        }

        String atob(String b64) {
            byte[] decoded = Base64.decode(b64, Base64.DEFAULT);
            return new String(decoded, StandardCharsets.ISO_8859_1);
        }

        String btoa(String binary) {
            byte[] bytes = binary.getBytes(StandardCharsets.ISO_8859_1);
            return Base64.encodeToString(bytes, Base64.NO_WRAP);
        }

        String utf8ToBase64(String text) {
            return Base64.encodeToString(text.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        }

        String base64ToUtf8(String b64) {
            return new String(Base64.decode(b64, Base64.DEFAULT), StandardCharsets.UTF_8);
        }

        String randomBytes(int size) {
            if (size < 0 || size > 65_536) return "";
            byte[] bytes = new byte[size];
            RANDOM.nextBytes(bytes);
            return Base64.encodeToString(bytes, Base64.NO_WRAP);
        }

        String md5(String value) {
            if (closed || value == null || value.length() > LIMIT) return "";
            try {
                byte[] bytes = MessageDigest.getInstance("MD5").digest(value.getBytes(StandardCharsets.UTF_8));
                StringBuilder hex = new StringBuilder();
                for (byte b : bytes) {
                    hex.append(Character.forDigit((b & 0xff) >>> 4, 16)).append(Character.forDigit(b & 15, 16));
                }
                return hex.toString();
            } catch (java.security.NoSuchAlgorithmException unsupported) { return ""; }
        }

        String aes(String data, String mode, String key, String iv) {
            if (closed || data == null || data.length() > LIMIT || mode.length() > 40 || key.length() > 68 || iv.length() > 32) return null;
            try { return LxCrypto.aes(data, mode, key, iv); }
            catch (java.security.GeneralSecurityException | IllegalArgumentException unavailable) { return null; }
        }

        String rsa(String data, String key, String padding) {
            if (closed || data == null || data.length() > 2_048 || key.length() > 4_096 || padding.length() > 80) return null;
            try { return LxCrypto.rsa(data, key, padding); }
            catch (java.security.GeneralSecurityException | IllegalArgumentException unavailable) { return null; }
        }

        String request(String address, String options) {
            if (closed || ++requests > 10 || options == null || options.length() > LIMIT) {
                return "{\"error\":\"请求超出时限或次数\"}";
            }
            try {
                JSONObject settings = new JSONObject(options);
                URI uri = networkAddress(scriptRequestAddress(address), allowedLocalHost);
                return httpRequest(uri, settings).toString();
            } catch (Exception unavailable) {
                return "{\"error\":\"音源网络请求失败\"}";
            }
        }

        private JSONObject httpRequest(URI uri, JSONObject settings) throws Exception {
            HttpURLConnection connection = Catalog.connect(uri.toString());
            connection.setInstanceFollowRedirects(false);
            int remaining = (int) TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
            if (closed || remaining <= 0) throw new SocketTimeoutException();
            int timeout = Math.max(1, Math.min(remaining, Math.min(3_500, settings.optInt("timeout", 3_500))));
            connection.setConnectTimeout(timeout);
            connection.setReadTimeout(timeout);
            String method = settings.optString("method", "GET").toUpperCase(Locale.ROOT);
            if (!method.equals("GET") && !method.equals("POST") && !method.equals("HEAD")) {
                throw new IOException("不支持的请求方法");
            }
            connection.setRequestMethod(method);
            JSONObject headers = settings.optJSONObject("headers");
            if (headers != null) {
                var keys = headers.keys();
                while (keys.hasNext()) {
                    String name = keys.next();
                    if (name.equalsIgnoreCase("Host") || name.equalsIgnoreCase("Content-Length")) continue;
                    connection.setRequestProperty(name, headers.optString(name));
                }
            }
            try {
                if (method.equals("POST") && (settings.has("body") || settings.has("form"))) {
                    String body = settings.optString("body");
                    JSONObject form = settings.optJSONObject("form");
                    if (form != null) {
                        StringBuilder encoded = new StringBuilder();
                        var keys = form.keys();
                        while (keys.hasNext()) {
                            String name = keys.next();
                            if (encoded.length() > 0) encoded.append('&');
                            encoded.append(Uri.encode(name)).append('=').append(Uri.encode(form.optString(name)));
                        }
                        body = encoded.toString();
                        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                    }
                    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                    connection.setDoOutput(true);
                    connection.setFixedLengthStreamingMode(bytes.length);
                    try (var output = connection.getOutputStream()) { output.write(bytes); }
                }
                int status = connection.getResponseCode();
                String body = "";
                try (var input = status < 400 ? connection.getInputStream() : connection.getErrorStream()) {
                    if (input != null) body = Catalog.read(input, LIMIT);
                }
                JSONObject responseHeaders = new JSONObject();
                for (var header : connection.getHeaderFields().entrySet()) {
                    if (header.getKey() != null) {
                        responseHeaders.put(header.getKey().toLowerCase(Locale.ROOT), String.join(", ", header.getValue()));
                    }
                }
                return new JSONObject().put("statusCode", status).put("body", body).put("headers", responseHeaders);
            } finally {
                connection.disconnect();
            }
        }
    }
}
