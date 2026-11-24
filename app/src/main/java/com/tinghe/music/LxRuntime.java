package com.tinghe.music;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class LxRuntime {
    private static final String ORIGIN = "https://lx.invalid/";
    private static final int LIMIT = 512 * 1024;
    private static final int SCRIPT_CHUNK = 24 * 1024;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String BOOTSTRAP = """
        (() => {
          const bridge = window.LxHost;
          const events = { request: 'request', inited: 'inited', updateAlert: 'updateAlert' };
          let handler, initialized;
          function finish(value) { bridge.finish(JSON.stringify(value)); }
          function fail() { finish({error: '洛雪脚本执行失败'}); }
          function unavailable(reason) {
            const code = Number(reason && (reason.statusCode || reason.status || reason.code));
            const message = String(reason && (reason.message || reason) || '');
            if ([401, 403, 404, 410, 451].includes(code)
                || /版权|下架|会员|无音源|未找到歌曲|地区限制|song not found|copyright|no (?:music|audio) url/i.test(message)) {
              finish({unavailable: true});
            } else fail();
          }
          const buffer = {
            from(input, encoding) {
              if (input instanceof ArrayBuffer) return new Uint8Array(input);
              if (typeof input !== 'string') return Uint8Array.from(input);
              if (encoding === 'base64') return Uint8Array.from(atob(input), c => c.charCodeAt(0));
              if (encoding === 'hex') return Uint8Array.from(input.match(/../g) || [], n => parseInt(n, 16));
              return new TextEncoder().encode(input);
            },
            bufToString(bytes, encoding) {
              if (encoding === 'base64') return btoa(Array.from(bytes, n => String.fromCharCode(n)).join(''));
              if (encoding === 'hex') return Array.from(bytes, n => n.toString(16).padStart(2, '0')).join('');
              return new TextDecoder().decode(bytes);
            },
          };
          const bytesFromHost = value => {
            if (typeof value !== 'string') throw new Error('洛雪加密接口参数无效');
            return buffer.from(value, 'base64');
          };
          const base64 = input => buffer.bufToString(buffer.from(input), 'base64');
          const crypto = {
            md5: input => bridge.md5(String(input)),
            str2md5: input => bridge.md5(String(input)),
            randomBytes: size => {
              if (!Number.isInteger(size) || size < 0 || size > 65536) throw new RangeError('随机字节长度无效');
              return window.crypto.getRandomValues(new Uint8Array(size));
            },
            aesEncrypt: (input, mode, key, iv) =>
              bytesFromHost(bridge.aes(base64(input), String(mode), base64(key), iv ? base64(iv) : '')),
            rsaEncrypt: (input, key, padding) =>
              bytesFromHost(bridge.rsa(base64(input), typeof key === 'string' ? key : buffer.bufToString(key), String(padding ?? ''))),
          };
          window.lx = {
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
              const timer = setTimeout(() => {
                let info;
                try { info = JSON.parse(bridge.request(String(url), JSON.stringify(options || {}))); }
                catch (_) { info = {error: '请求失败'}; }
                if (info.error) { callback(new Error(info.error), null, null); return; }
                let body = info.body;
                try { body = JSON.parse(body); } catch (_) {}
                info.body = body;
                info.status = info.statusCode;
                callback(null, info, body);
              }, 0);
              const cancel = () => clearTimeout(timer);
              cancel.abort = cancel;
              return cancel;
            },
            utils: { buffer, crypto },
          };
          window.addEventListener('unhandledrejection', event => {
            event.preventDefault();
            fail();
          });
          let payload, running = false, evaluated = false;
          function dispatch() {
            if (!evaluated || !initialized || running) return;
            running = true;
            const sources = initialized.sources || (initialized.info && initialized.info.sources);
            if (initialized.status === false || !sources || !handler) { fail(); return; }
            if (!payload) { finish({sources}); return; }
            Promise.resolve().then(() => handler(payload)).then(value => {
              if (value && typeof value === 'object'
                  && (value.success === false || value.error || Number(value.statusCode || value.code) >= 400)) {
                unavailable(value);
                return;
              }
              const url = typeof value === 'string' ? value : value && value.url;
              if (typeof url !== 'string' || !url.trim().length) finish({unavailable: true});
              else finish({url});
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
          window.startLx = (script, input) => {
            payload = input;
            window.lx.currentScriptInfo = Object.freeze(scriptInfo(script));
            try { (0, eval)(script); }
            catch (_) { fail(); return; }
            evaluated = true;
            dispatch();
          };
        })();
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
            // Some LX scripts pass JSON in a query parameter before escaping it.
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
        int timeout = Math.min(10_000, PlaybackFallback.remainingNetworkTime());
        CompletableFuture<String> outcome = new CompletableFuture<>();
        Session session = new Session(context.getApplicationContext(), outcome, scriptAddress, timeout);
        MAIN.post(() -> session.start(script, payload));
        try {
            JSONObject message = new JSONObject(outcome.get(timeout, TimeUnit.MILLISECONDS));
            if (message.optBoolean("unavailable")) throw new Catalog.Restricted();
            if (message.has("error")) throw new IOException(message.optString("error"));
            return message;
        } catch (TimeoutException unavailable) {
            throw new java.net.SocketTimeoutException("脚本未在时限内返回结果");
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            throw new IOException("音源请求已取消", cancelled);
        } catch (ExecutionException | org.json.JSONException failed) {
            throw new IOException("无法运行洛雪脚本", failed);
        } finally {
            session.closed = true;
            MAIN.post(session::close);
        }
    }

    public static final class Session {
        private final Context context;
        private final CompletableFuture<String> outcome;
        private final String allowedLocalHost;
        private final long deadline;
        private WebView view;
        private volatile boolean closed;
        private int requests;

        Session(Context context, CompletableFuture<String> outcome, String scriptUrl, int timeout) {
            this.context = context;
            this.outcome = outcome;
            allowedLocalHost = URI.create(scriptUrl).getHost();
            deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeout);
        }

        @SuppressLint("SetJavaScriptEnabled")
        void start(String script, JSONObject payload) {
            if (closed) return;
            try {
                view = new WebView(context);
                view.getSettings().setJavaScriptEnabled(true);
                view.getSettings().setAllowFileAccess(false);
                view.getSettings().setAllowContentAccess(false);
                view.getSettings().setBlockNetworkLoads(true);
                view.addJavascriptInterface(this, "LxHost");
                view.setWebViewClient(new WebViewClient() {
                    private boolean started;

                    @Override public boolean shouldOverrideUrlLoading(WebView web, WebResourceRequest request) { return true; }

                    @Override public WebResourceResponse shouldInterceptRequest(WebView web, WebResourceRequest request) {
                        return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
                    }

                    @Override public void onPageFinished(WebView web, String url) {
                        if (closed || started) return;
                        started = true;
                        web.evaluateJavascript(BOOTSTRAP + "\nwindow.tingheScriptChunks=[];", ignored -> evaluateChunk(script, payload, 0));
                    }

                    @Override public boolean onRenderProcessGone(WebView web, RenderProcessGoneDetail detail) {
                        outcome.completeExceptionally(new IOException("脚本运行环境已关闭"));
                        close();
                        return true;
                    }
                });
                view.loadDataWithBaseURL(ORIGIN, "<!doctype html><meta charset=utf-8>", "text/html", "utf-8", null);
            } catch (RuntimeException failed) {
                outcome.completeExceptionally(failed);
            }
        }

        private void evaluateChunk(String script, JSONObject payload, int offset) {
            if (closed || view == null) return;
            if (offset == script.length()) {
                view.evaluateJavascript("startLx(window.tingheScriptChunks.join(''),"
                        + (payload == null ? "null" : payload.toString()) + ");delete window.tingheScriptChunks;", null);
                return;
            }
            int end = Math.min(offset + SCRIPT_CHUNK, script.length());
            if (end < script.length() && Character.isHighSurrogate(script.charAt(end - 1))) end--;
            int next = end;
            view.evaluateJavascript("window.tingheScriptChunks.push(" + JSONObject.quote(script.substring(offset, end))
                    + ");", ignored -> evaluateChunk(script, payload, next));
        }

        void close() {
            closed = true;
            WebView current = view;
            view = null;
            if (current == null) return;
            if (!outcome.isDone() && Build.VERSION.SDK_INT >= 29 && current.getWebViewRenderProcess() != null) {
                current.getWebViewRenderProcess().terminate();
            }
            current.removeJavascriptInterface("LxHost");
            current.destroy();
        }

        @JavascriptInterface public void finish(String value) {
            if (!closed && value.length() <= 32_768) outcome.complete(value);
        }

        @JavascriptInterface public String md5(String value) {
            if (closed || value.length() > LIMIT) return "";
            try {
                byte[] bytes = MessageDigest.getInstance("MD5").digest(value.getBytes(StandardCharsets.UTF_8));
                StringBuilder hex = new StringBuilder();
                for (byte b : bytes) {
                    hex.append(Character.forDigit((b & 0xff) >>> 4, 16)).append(Character.forDigit(b & 15, 16));
                }
                return hex.toString();
            } catch (java.security.NoSuchAlgorithmException unsupported) { return ""; }
        }

        @JavascriptInterface public String aes(String data, String mode, String key, String iv) {
            if (closed || data.length() > LIMIT || mode.length() > 40 || key.length() > 68 || iv.length() > 32) return null;
            try { return LxCrypto.aes(data, mode, key, iv); }
            catch (java.security.GeneralSecurityException | IllegalArgumentException unavailable) { return null; }
        }

        @JavascriptInterface public String rsa(String data, String key, String padding) {
            if (closed || data.length() > 2_048 || key.length() > 4_096 || padding.length() > 80) return null;
            try { return LxCrypto.rsa(data, key, padding); }
            catch (java.security.GeneralSecurityException | IllegalArgumentException unavailable) { return null; }
        }

        @JavascriptInterface public String request(String address, String options) {
            if (closed || ++requests > 10 || options.length() > LIMIT) return "{\"error\":\"请求超出时限或次数\"}";
            try {
                JSONObject settings = new JSONObject(options);
                URI uri = networkAddress(scriptRequestAddress(address), allowedLocalHost);
                return request(uri, settings).toString();
            } catch (Exception unavailable) {
                return "{\"error\":\"音源网络请求失败\"}";
            }
        }

        private JSONObject request(URI uri, JSONObject settings) throws Exception {
            HttpURLConnection connection = Catalog.connect(uri.toString());
            connection.setInstanceFollowRedirects(false);
            int remaining = (int) TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
            if (closed || remaining <= 0) throw new java.net.SocketTimeoutException();
            int timeout = Math.max(1, Math.min(remaining, Math.min(3_500, settings.optInt("timeout", 3_500))));
            connection.setConnectTimeout(timeout);
            connection.setReadTimeout(timeout);
            String method = settings.optString("method", "GET").toUpperCase(Locale.ROOT);
            if (!method.equals("GET") && !method.equals("POST") && !method.equals("HEAD")) throw new IOException("不支持的请求方法");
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
                    if (header.getKey() != null) responseHeaders.put(header.getKey().toLowerCase(Locale.ROOT), String.join(", ", header.getValue()));
                }
                return new JSONObject().put("statusCode", status).put("body", body).put("headers", responseHeaders);
            } finally { connection.disconnect(); }
        }
    }
}
