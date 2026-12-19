package ir.hamyar.assistant;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Minimal OpenAI-compatible client built on HttpURLConnection + org.json.
 * Works with AvalAI, GapGPT, OpenRouter, OpenAI and any compatible gateway.
 */
public final class AiClient {

    private static final int CONNECT_TIMEOUT = 15000;
    private static final int CHAT_READ_TIMEOUT = 120000;
    private static final int AUDIO_READ_TIMEOUT = 90000;

    private AiClient() {
    }

    public static class ApiException extends Exception {
        public ApiException(String message) {
            super(message);
        }
    }

    public interface StreamListener {
        void onDelta(String text);
    }

    public static class ToolCall {
        public String id = "";
        public String name = "";
        public String arguments = "";
    }

    public static class ChatResult {
        public String content = "";
        public final List<ToolCall> toolCalls = new ArrayList<>();
    }

    public static String normalizeBaseUrl(String raw) {
        String b = raw == null ? "" : raw.trim();
        if (b.isEmpty()) {
            b = AppPrefs.BASE_AVALAI;
        }
        if (!b.startsWith("http://") && !b.startsWith("https://")) {
            b = "https://" + b;
        }
        while (b.endsWith("/")) {
            b = b.substring(0, b.length() - 1);
        }
        String[] suffixes = {"/chat/completions", "/audio/transcriptions", "/audio/speech", "/responses", "/models"};
        for (String suffix : suffixes) {
            if (b.endsWith(suffix)) {
                b = b.substring(0, b.length() - suffix.length());
                break;
            }
        }
        return b;
    }

    private static void requireKey(String apiKey) throws ApiException {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new ApiException("کلید API تنظیم نشده است. اول از تنظیمات کلید را وارد کن.");
        }
    }

    private static HttpURLConnection open(String url, String apiKey, String method, String accept,
                                          int connectMs, int readMs) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(connectMs);
        c.setReadTimeout(readMs);
        c.setUseCaches(false);
        c.setDoInput(true);
        c.setRequestProperty("Authorization", "Bearer " + (apiKey == null ? "" : apiKey.trim()));
        c.setRequestProperty("Accept", accept);
        c.setRequestProperty("User-Agent", "Hamyar/1.0 (Android)");
        return c;
    }

    // ---------------------------------------------------------------------
    // Chat completions (streaming SSE + tool calls, with non-stream fallback)
    // ---------------------------------------------------------------------

    public static ChatResult streamChat(String baseUrl, String apiKey, String model,
                                        JSONArray messages, JSONArray tools, String reasoningEffort,
                                        StreamListener listener) throws ApiException {
        requireKey(apiKey);
        if (model == null || model.trim().isEmpty()) {
            throw new ApiException("نام مدل گفتگو در تنظیمات خالی است.");
        }
        String effort = reasoningEffort == null ? "" : reasoningEffort.trim();
        boolean sendEffort = !effort.isEmpty();
        HttpURLConnection conn = null;
        try {
            String url = normalizeBaseUrl(baseUrl) + "/chat/completions";
            // Two attempts at most: if the server rejects the optional reasoning_effort
            // parameter (some third-party gateways do), transparently retry without it.
            for (int attempt = 0; attempt < 2; attempt++) {
                JSONObject body = new JSONObject();
                body.put("model", model.trim());
                body.put("messages", messages);
                body.put("stream", true);
                if (tools != null && tools.length() > 0) {
                    body.put("tools", tools);
                    body.put("tool_choice", "auto");
                }
                if (sendEffort) {
                    body.put("reasoning_effort", effort);
                }

                conn = open(url, apiKey, "POST", "text/event-stream, application/json", CONNECT_TIMEOUT, CHAT_READ_TIMEOUT);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(payload.length);
                OutputStream os = conn.getOutputStream();
                os.write(payload);
                os.flush();
                os.close();

                int code = conn.getResponseCode();
                if (code >= 400) {
                    String rawErr = readAll(conn.getErrorStream());
                    if (sendEffort && attempt == 0 && (code == 400 || code == 422)
                            && looksLikeEffortRejected(rawErr)) {
                        conn.disconnect();
                        conn = null;
                        sendEffort = false;
                        continue;
                    }
                    throw new ApiException(httpError(code, rawErr));
                }

                String contentType = conn.getContentType();
                InputStream in = conn.getInputStream();
                if (contentType != null && contentType.toLowerCase().contains("application/json")
                        && !contentType.toLowerCase().contains("event-stream")) {
                    // Some gateways ignore stream=true and return a regular completion.
                    ChatResult res = parseFullResponse(readAll(in));
                    if (res.content != null && !res.content.isEmpty() && listener != null) {
                        listener.onDelta(res.content);
                    }
                    return res;
                }
                return parseSse(in, listener);
            }
            throw new ApiException("ارسال درخواست به مدل ممکن نشد.");
        } catch (ApiException e) {
            throw e;
        } catch (SocketTimeoutException e) {
            throw new ApiException("زمان انتظار برای پاسخ سرور تمام شد. اتصال اینترنت را بررسی کن.");
        } catch (UnknownHostException e) {
            throw new ApiException("اتصال به سرور برقرار نشد. اینترنت یا آدرس سرویس را بررسی کن.");
        } catch (javax.net.ssl.SSLException e) {
            throw new ApiException("خطای امنیتی در اتصال به سرور (SSL). آدرس سرویس را بررسی کن.");
        } catch (IOException e) {
            throw new ApiException("خطا در ارتباط با سرور: " + safeMessage(e));
        } catch (Exception e) {
            throw new ApiException("خطای غیرمنتظره: " + safeMessage(e));
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static boolean looksLikeEffortRejected(String raw) {
        String s = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        return s.contains("reasoning") || s.contains("unsupported") || s.contains("unknown parameter")
                || s.contains("unrecognized") || s.contains("extra inputs") || s.contains("not permitted");
    }

    private static ChatResult parseSse(InputStream in, StreamListener listener) throws IOException, ApiException {
        ChatResult result = new ChatResult();
        StringBuilder content = new StringBuilder();
        TreeMap<Integer, ToolCall> calls = new TreeMap<>();
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isEmpty() || line.startsWith(":") || line.startsWith("event:") || line.startsWith("id:")) {
                continue;
            }
            if (!line.startsWith("data:")) {
                continue;
            }
            String data = line.substring(5).trim();
            if (data.isEmpty()) {
                continue;
            }
            if ("[DONE]".equals(data)) {
                break;
            }
            JSONObject obj;
            try {
                obj = new JSONObject(data);
            } catch (Exception e) {
                continue;
            }
            if (obj.has("error") && !obj.isNull("error")) {
                throw new ApiException("خطای مدل: " + extractErrorMessage(obj.toString()));
            }
            JSONArray choices = obj.optJSONArray("choices");
            if (choices == null || choices.length() == 0) {
                continue;
            }
            JSONObject choice = choices.optJSONObject(0);
            if (choice == null) {
                continue;
            }
            JSONObject delta = choice.optJSONObject("delta");
            if (delta == null) {
                // Rare: some proxies put the final message instead of delta.
                JSONObject msg = choice.optJSONObject("message");
                if (msg != null) {
                    String piece = msg.optString("content", "");
                    if (!piece.isEmpty() && !msg.isNull("content")) {
                        content.append(piece);
                        if (listener != null) {
                            listener.onDelta(piece);
                        }
                    }
                }
                continue;
            }
            if (delta.has("content") && !delta.isNull("content")) {
                String piece = delta.optString("content", "");
                if (!piece.isEmpty()) {
                    content.append(piece);
                    if (listener != null) {
                        try {
                            listener.onDelta(piece);
                        } catch (Exception ignored) {
                        }
                    }
                }
            }
            JSONArray toolCalls = delta.optJSONArray("tool_calls");
            if (toolCalls != null) {
                for (int i = 0; i < toolCalls.length(); i++) {
                    JSONObject tc = toolCalls.optJSONObject(i);
                    if (tc == null) {
                        continue;
                    }
                    int index = tc.optInt("index", i);
                    ToolCall call = calls.get(index);
                    if (call == null) {
                        call = new ToolCall();
                        calls.put(index, call);
                    }
                    String id = tc.optString("id", "");
                    if (!id.isEmpty()) {
                        call.id = id;
                    }
                    JSONObject fn = tc.optJSONObject("function");
                    if (fn != null) {
                        if (fn.has("name") && !fn.isNull("name")) {
                            String name = fn.optString("name", "");
                            if (!name.isEmpty()) {
                                if (call.name.isEmpty()) {
                                    call.name = name;
                                } else if (!call.name.equals(name) && !call.name.endsWith(name)) {
                                    call.name += name;
                                }
                            }
                        }
                        if (fn.has("arguments") && !fn.isNull("arguments")) {
                            call.arguments += fn.optString("arguments", "");
                        }
                    }
                }
            }
        }
        result.content = content.toString().trim();
        int auto = 0;
        for (Map.Entry<Integer, ToolCall> e : calls.entrySet()) {
            ToolCall c = e.getValue();
            if (c.name == null || c.name.isEmpty()) {
                continue;
            }
            if (c.id == null || c.id.isEmpty()) {
                c.id = "call_" + (auto++);
            }
            result.toolCalls.add(c);
        }
        if (result.content.isEmpty() && result.toolCalls.isEmpty()) {
            throw new ApiException("پاسخی از مدل دریافت نشد. اتصال یا نام مدل را بررسی کن.");
        }
        return result;
    }

    private static ChatResult parseFullResponse(String raw) throws ApiException {
        try {
            JSONObject obj = new JSONObject(raw);
            if (obj.has("error") && !obj.isNull("error")) {
                throw new ApiException("خطای مدل: " + extractErrorMessage(raw));
            }
            JSONArray choices = obj.optJSONArray("choices");
            if (choices == null || choices.length() == 0) {
                throw new ApiException("پاسخ نامعتبر از سرور دریافت شد.");
            }
            JSONObject msg = choices.getJSONObject(0).optJSONObject("message");
            if (msg == null) {
                throw new ApiException("پاسخ نامعتبر از سرور دریافت شد.");
            }
            ChatResult res = new ChatResult();
            if (msg.has("content") && !msg.isNull("content")) {
                res.content = msg.optString("content", "").trim();
            }
            JSONArray tcs = msg.optJSONArray("tool_calls");
            if (tcs != null) {
                for (int i = 0; i < tcs.length(); i++) {
                    JSONObject tc = tcs.optJSONObject(i);
                    if (tc == null) {
                        continue;
                    }
                    JSONObject fn = tc.optJSONObject("function");
                    if (fn == null) {
                        continue;
                    }
                    ToolCall c = new ToolCall();
                    c.id = tc.optString("id", "call_" + i);
                    c.name = fn.optString("name", "");
                    c.arguments = fn.optString("arguments", "");
                    if (!c.name.isEmpty()) {
                        res.toolCalls.add(c);
                    }
                }
            }
            return res;
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException("پاسخ نامعتبر از سرور دریافت شد.");
        }
    }

    // ---------------------------------------------------------------------
    // Speech to text
    // ---------------------------------------------------------------------

    public static String transcribe(String baseUrl, String apiKey, String model, File wav) throws ApiException {
        return transcribe(baseUrl, apiKey, model, wav, "");
    }

    public static String transcribe(String baseUrl, String apiKey, String model, File wav, String hints) throws ApiException {
        requireKey(apiKey);
        if (model == null || model.trim().isEmpty()) {
            throw new ApiException("نام مدل تبدیل صدا به متن در تنظیمات خالی است.");
        }
        if (wav == null || !wav.exists() || wav.length() == 0) {
            throw new ApiException("فایل صوتی برای تبدیل پیدا نشد.");
        }
        String m = model.trim();
        HttpURLConnection conn = null;
        try {
            byte[] audio = readBytes(new FileInputStream(wav));
            String boundary = "----HamyarBoundary" + System.currentTimeMillis();
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            writeField(body, boundary, "model", m);
            writeField(body, boundary, "response_format", "json");
            boolean newTranscribe = "gpt-transcribe".equalsIgnoreCase(m);
            if (!newTranscribe) {
                writeField(body, boundary, "language", "fa");
            }
            if (!m.toLowerCase().contains("diarize") && !newTranscribe) {
                // Accent-tolerant Persian prompt: colloquial Iranian Persian, possibly mixed with
                // English app/contact names; user-supplied hints help with names and slang.
                StringBuilder prompt = new StringBuilder();
                prompt.append("مکالمه‌ی فارسی محاوره‌ای و روزمره‌ی ایرانی؛ گوینده ممکن است لهجه یا تلفظ خاصی داشته باشد، یا کلمات انگلیسی و نام برنامه‌ها و مخاطبین را فارسی یا انگلیسی بگوید. متن را با املای درست و طبیعی فارسی بنویس.");
                if (hints != null && !hints.trim().isEmpty()) {
                    prompt.append(" واژه‌های خاص: ").append(TextUtil.truncate(hints.trim(), 280)).append(".");
                }
                writeField(body, boundary, "prompt", prompt.toString());
            }
            body.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
            body.write("Content-Disposition: form-data; name=\"file\"; filename=\"voice.wav\"\r\n".getBytes(StandardCharsets.UTF_8));
            body.write("Content-Type: audio/wav\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            body.write(audio);
            body.write("\r\n".getBytes(StandardCharsets.UTF_8));
            body.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            byte[] payload = body.toByteArray();

            String url = normalizeBaseUrl(baseUrl) + "/audio/transcriptions";
            conn = open(url, apiKey, "POST", "application/json", CONNECT_TIMEOUT, AUDIO_READ_TIMEOUT);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            conn.setFixedLengthStreamingMode(payload.length);
            OutputStream os = conn.getOutputStream();
            os.write(payload);
            os.flush();
            os.close();

            int code = conn.getResponseCode();
            if (code >= 400) {
                throw new ApiException(httpError(code, readAll(conn.getErrorStream())));
            }
            String raw = readAll(conn.getInputStream()).trim();
            String text;
            try {
                JSONObject obj = new JSONObject(raw);
                if (obj.has("error") && !obj.isNull("error")) {
                    throw new ApiException("خطای تشخیص گفتار: " + extractErrorMessage(raw));
                }
                text = obj.optString("text", "");
            } catch (ApiException e) {
                throw e;
            } catch (Exception e) {
                text = raw;
            }
            text = text == null ? "" : text.trim();
            if (text.isEmpty()) {
                throw new ApiException("چیزی نشنیدم. واضح‌تر و نزدیک‌تر به میکروفون صحبت کن.");
            }
            return text;
        } catch (ApiException e) {
            throw e;
        } catch (SocketTimeoutException e) {
            throw new ApiException("تبدیل صدا به متن طول کشید و زمان تمام شد. دوباره امتحان کن.");
        } catch (UnknownHostException e) {
            throw new ApiException("اتصال به سرور برقرار نشد. اینترنت را بررسی کن.");
        } catch (IOException e) {
            throw new ApiException("خطا در تبدیل صدا به متن: " + safeMessage(e));
        } catch (Exception e) {
            throw new ApiException("خطای غیرمنتظره در تبدیل صدا به متن: " + safeMessage(e));
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static void writeField(ByteArrayOutputStream out, String boundary, String name, String value) throws IOException {
        out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(value.getBytes(StandardCharsets.UTF_8));
        out.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }

    // ---------------------------------------------------------------------
    // Text to speech
    // ---------------------------------------------------------------------

    public static void synthesize(String baseUrl, String apiKey, String model, String voice, String lang,
                                  String text, File outFile) throws ApiException {
        requireKey(apiKey);
        if (model == null || model.trim().isEmpty()) {
            throw new ApiException("نام مدل گفتار در تنظیمات خالی است.");
        }
        if (text == null || text.trim().isEmpty()) {
            throw new ApiException("متنی برای خواندن نیست.");
        }
        HttpURLConnection conn = null;
        try {
            JSONObject body = new JSONObject();
            body.put("model", model.trim());
            body.put("input", TextUtil.truncate(text.trim(), 3900));
            body.put("response_format", "mp3");
            String m = model.trim().toLowerCase();
            String v = voice == null ? "" : voice.trim();
            if (m.contains("gemini")) {
                JSONObject voiceObj = new JSONObject();
                voiceObj.put("name", v.isEmpty() ? AppPrefs.DEFAULT_TTS_VOICE : v);
                voiceObj.put("languageCode", (lang == null || lang.trim().isEmpty()) ? AppPrefs.DEFAULT_TTS_LANG : lang.trim());
                body.put("voice", voiceObj);
            } else {
                body.put("voice", v.isEmpty() ? "alloy" : v);
            }

            String url = normalizeBaseUrl(baseUrl) + "/audio/speech";
            conn = open(url, apiKey, "POST", "audio/mpeg, audio/wav, application/json", CONNECT_TIMEOUT, AUDIO_READ_TIMEOUT);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);
            OutputStream os = conn.getOutputStream();
            os.write(payload);
            os.flush();
            os.close();

            int code = conn.getResponseCode();
            if (code >= 400) {
                throw new ApiException(httpError(code, readAll(conn.getErrorStream())));
            }
            String contentType = conn.getContentType();
            byte[] data = readBytes(conn.getInputStream());
            if (data.length < 100) {
                throw new ApiException("فایل صوتی خالی از سرویس گفتار دریافت شد.");
            }
            if (contentType != null && contentType.toLowerCase().contains("json")) {
                String raw = new String(data, StandardCharsets.UTF_8);
                throw new ApiException("خطای سرویس گفتار: " + extractErrorMessage(raw));
            }
            File parent = outFile.getParentFile();
            if (parent != null && !parent.exists()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            FileOutputStream fos = new FileOutputStream(outFile);
            fos.write(data);
            fos.flush();
            fos.close();
        } catch (ApiException e) {
            throw e;
        } catch (SocketTimeoutException e) {
            throw new ApiException("سرویس گفتار پاسخ نداد و زمان تمام شد.");
        } catch (UnknownHostException e) {
            throw new ApiException("اتصال به سرور برقرار نشد.");
        } catch (IOException e) {
            throw new ApiException("خطا در تولید گفتار: " + safeMessage(e));
        } catch (Exception e) {
            throw new ApiException("خطای غیرمنتظره در تولید گفتار: " + safeMessage(e));
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    // ---------------------------------------------------------------------
    // Web search (AvalAI /v1/search -> Serper)
    // ---------------------------------------------------------------------

    public static String webSearch(String baseUrl, String apiKey, String query) throws ApiException {
        return webSearch(baseUrl, apiKey, query, "fa");
    }

    public static String webSearch(String baseUrl, String apiKey, String query, String hl) throws ApiException {
        requireKey(apiKey);
        if (query == null || query.trim().isEmpty()) {
            throw new ApiException("عبارت جستجو خالی است.");
        }
        HttpURLConnection conn = null;
        try {
            JSONObject body = new JSONObject();
            body.put("query", query.trim());
            body.put("search_tool_name", "serper-search");
            body.put("max_results", 6);
            body.put("hl", (hl == null || hl.isEmpty()) ? "fa" : hl);

            String url = normalizeBaseUrl(baseUrl) + "/search";
            conn = open(url, apiKey, "POST", "application/json", CONNECT_TIMEOUT, 45000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);
            OutputStream os = conn.getOutputStream();
            os.write(payload);
            os.flush();
            os.close();

            int code = conn.getResponseCode();
            if (code >= 400) {
                if (code == 404) {
                    throw new ApiException("جستجوی وب در این سرویس‌دهنده در دسترس نیست.");
                }
                throw new ApiException(httpError(code, readAll(conn.getErrorStream())));
            }
            String raw = readAll(conn.getInputStream());
            JSONObject obj = new JSONObject(raw);
            JSONArray results = obj.optJSONArray("results");
            JSONArray compact = new JSONArray();
            if (results != null) {
                for (int i = 0; i < results.length() && compact.length() < 6; i++) {
                    JSONObject r = results.optJSONObject(i);
                    if (r == null) {
                        continue;
                    }
                    JSONObject item = new JSONObject();
                    item.put("title", TextUtil.truncate(r.optString("title", ""), 160));
                    item.put("url", TextUtil.truncate(r.optString("url", ""), 220));
                    item.put("snippet", TextUtil.truncate(r.optString("snippet", ""), 420));
                    String date = r.optString("date", "");
                    if (!date.isEmpty()) {
                        item.put("date", TextUtil.truncate(date, 40));
                    }
                    compact.put(item);
                }
            }
            JSONObject out = new JSONObject();
            out.put("query", query.trim());
            out.put("results", compact);
            if (compact.length() == 0) {
                out.put("note", "نتیجه‌ای پیدا نشد. عبارت جستجو را ساده‌تر یا به انگلیسی امتحان کن.");
            }
            return out.toString();
        } catch (ApiException e) {
            throw e;
        } catch (SocketTimeoutException e) {
            throw new ApiException("جستجوی وب زمان زیادی طول کشید.");
        } catch (UnknownHostException e) {
            throw new ApiException("اتصال به سرور برای جستجوی وب برقرار نشد.");
        } catch (IOException e) {
            throw new ApiException("خطا در جستجوی وب: " + safeMessage(e));
        } catch (Exception e) {
            throw new ApiException("خطای غیرمنتظره در جستجوی وب: " + safeMessage(e));
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    // ---------------------------------------------------------------------
    // Connection test
    // ---------------------------------------------------------------------

    public static String testConnection(String baseUrl, String apiKey) {
        HttpURLConnection conn = null;
        try {
            requireKey(apiKey);
            String url = normalizeBaseUrl(baseUrl) + "/models";
            conn = open(url, apiKey, "GET", "application/json", CONNECT_TIMEOUT, 30000);
            int code = conn.getResponseCode();
            if (code >= 400) {
                return "❌ " + httpError(code, readAll(conn.getErrorStream()));
            }
            String raw = readAll(conn.getInputStream());
            int count = 0;
            try {
                JSONArray data = new JSONObject(raw).optJSONArray("data");
                if (data != null) {
                    count = data.length();
                }
            } catch (Exception ignored) {
            }
            if (count > 0) {
                return "✅ اتصال موفق بود — " + TextUtil.toPersianDigits(String.valueOf(count)) + " مدل در دسترس است.";
            }
            return "✅ اتصال به سرور برقرار شد.";
        } catch (ApiException e) {
            return "❌ " + e.getMessage();
        } catch (Exception e) {
            return "❌ " + safeMessage(e);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private static String httpError(int code, String body) {
        String detail = extractErrorMessage(body == null ? "" : body);
        String prefix;
        switch (code) {
            case 400:
                prefix = "درخواست نامعتبر بود";
                break;
            case 401:
                prefix = "کلید API نامعتبر است";
                break;
            case 402:
                prefix = "اعتبار حساب سرویس‌دهنده کافی نیست";
                break;
            case 403:
                prefix = "دسترسی به این مدل یا سرویس مجاز نیست";
                break;
            case 404:
                prefix = "آدرس سرویس یا نام مدل پیدا نشد";
                break;
            case 413:
                prefix = "حجم درخواست بیش از حد مجاز است";
                break;
            case 429:
                prefix = "محدودیت درخواست یا اتمام اعتبار سرویس‌دهنده";
                break;
            default:
                prefix = code >= 500 ? "سرور سرویس‌دهنده موقتاً دچار مشکل شده" : "خطای سرویس‌دهنده";
                break;
        }
        return prefix + " (کد " + code + ")" + (detail.isEmpty() ? "" : ": " + detail);
    }

    private static String extractErrorMessage(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.isEmpty()) {
            return "";
        }
        try {
            JSONObject obj = new JSONObject(s);
            if (obj.has("error") && !obj.isNull("error")) {
                Object err = obj.get("error");
                if (err instanceof JSONObject) {
                    String msg = ((JSONObject) err).optString("message", "");
                    if (!msg.isEmpty()) {
                        return TextUtil.truncate(msg, 320);
                    }
                } else {
                    return TextUtil.truncate(String.valueOf(err), 320);
                }
            }
            for (String key : new String[]{"message", "detail", "error_description"}) {
                if (obj.has(key) && !obj.isNull(key)) {
                    String msg = obj.optString(key, "");
                    if (!msg.isEmpty()) {
                        return TextUtil.truncate(msg, 320);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        s = s.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
        return TextUtil.truncate(s, 240);
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) {
            return "";
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            try {
                in.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static byte[] readBytes(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            try {
                in.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static String safeMessage(Exception e) {
        String m = e.getMessage();
        return m == null || m.trim().isEmpty() ? e.getClass().getSimpleName() : TextUtil.truncate(m, 200);
    }
}
