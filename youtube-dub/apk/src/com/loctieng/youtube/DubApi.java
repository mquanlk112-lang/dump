package com.loctieng.youtube;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Client gọi API youtube-dub (tìm video, tạo job, theo dõi tiến độ, tải audio từng đoạn). */
public final class DubApi {
    public static class ApiException extends Exception {
        public final int status;

        public ApiException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    public static final class Health {
        public final boolean ok;
        public final boolean groqConfigured;
        public final boolean geminiConfigured;
        public final String translateProvider;
        public final String sttProvider;
        public final boolean translateConfigured;
        public final boolean sttConfigured;

        Health(boolean ok, boolean groq, boolean gemini, String translateProvider, String sttProvider,
               boolean translateConfigured, boolean sttConfigured) {
            this.ok = ok;
            this.groqConfigured = groq;
            this.geminiConfigured = gemini;
            this.translateProvider = translateProvider;
            this.sttProvider = sttProvider;
            this.translateConfigured = translateConfigured;
            this.sttConfigured = sttConfigured;
        }
    }

    public static final class Resolved {
        public final String videoId;
        public final String url;
        public final String title;
        public final String channel;
        public final double duration;

        Resolved(String videoId, String url, String title, String channel, double duration) {
            this.videoId = videoId;
            this.url = url;
            this.title = title;
            this.channel = channel;
            this.duration = duration;
        }
    }

    public static final class Chunk {
        public final int index;
        public final double start;
        public final double end;
        public final String status;
        public final String error;

        Chunk(int index, double start, double end, String status, String error) {
            this.index = index;
            this.start = start;
            this.end = end;
            this.status = status;
            this.error = error;
        }
    }

    public static final class Job {
        public final String id;
        public final String videoId;
        public final String url;
        public final String title;
        public final String language;
        public final String sourceType;
        public final String status;
        public final String error;
        public final String analysisMessage;
        public final String voice;
        public final double rate;
        public final double duration;
        public final List<Chunk> chunks;
        public final int done;
        public final int total;

        Job(String id, String videoId, String url, String title, String language, String sourceType,
            String status, String error, String analysisMessage, String voice, double rate,
            double duration, List<Chunk> chunks, int done, int total) {
            this.id = id;
            this.videoId = videoId;
            this.url = url;
            this.title = title;
            this.language = language;
            this.sourceType = sourceType;
            this.status = status;
            this.error = error;
            this.analysisMessage = analysisMessage;
            this.voice = voice;
            this.rate = rate;
            this.duration = duration;
            this.chunks = chunks;
            this.done = done;
            this.total = total;
        }
    }

    private final String base;

    public DubApi(String baseUrl) {
        String value = baseUrl == null ? "" : baseUrl.trim();
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        this.base = value;
    }

    private static String str(JSONObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return "";
        return obj.optString(key, "");
    }

    private JSONObject request(String method, String path, JSONObject body, int readTimeoutMs)
            throws ApiException {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(base + path);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(readTimeoutMs);
            conn.setRequestProperty("Accept", "application/json");
            if (body != null) {
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(bytes);
                }
            }
            int status = conn.getResponseCode();
            InputStream stream = status >= 200 && status < 300 ? conn.getInputStream() : conn.getErrorStream();
            String raw = readAll(stream);
            JSONObject json = null;
            if (raw != null && !raw.trim().isEmpty()) {
                try {
                    json = new JSONObject(raw);
                } catch (Exception ignored) {
                    json = null;
                }
            }
            if (status < 200 || status >= 300) {
                String message = json != null ? str(json, "error") : "";
                if (message.isEmpty()) message = "Máy chủ trả về lỗi " + status + ".";
                throw new ApiException(status, message);
            }
            if (json == null) throw new ApiException(502, "Máy chủ trả về dữ liệu không hợp lệ.");
            return json;
        } catch (ApiException e) {
            throw e;
        } catch (IOException e) {
            throw new ApiException(0, "Không kết nối được máy chủ. Kiểm tra mạng hoặc địa chỉ máy chủ nhé.");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readAll(InputStream stream) throws IOException {
        if (stream == null) return "";
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int read;
        while ((read = stream.read(chunk)) != -1) {
            buffer.write(chunk, 0, read);
        }
        stream.close();
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }

    private static Job parseJob(JSONObject obj) {
        String id = str(obj, "id");
        String videoId = str(obj, "videoId");
        String url = str(obj, "url");
        String title = str(obj, "title");
        String language = str(obj, "language");
        String sourceType = str(obj, "sourceType");
        String status = str(obj, "status");
        String error = str(obj, "error");
        String analysisMessage = str(obj, "analysisMessage");
        String voice = str(obj, "voice");
        double rate = obj.optDouble("rate", 1);
        double duration = obj.optDouble("duration", 0);
        List<Chunk> chunks = new ArrayList<>();
        JSONArray arr = obj.optJSONArray("chunks");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject c = arr.optJSONObject(i);
                if (c == null) continue;
                chunks.add(new Chunk(
                        c.optInt("index", i),
                        c.optDouble("start", 0),
                        c.optDouble("end", 0),
                        str(c, "status"),
                        str(c, "error")
                ));
            }
        }
        int done = 0;
        for (Chunk c : chunks) {
            if ("done".equals(c.status)) done++;
        }
        int total = chunks.size();
        JSONObject progress = obj.optJSONObject("progress");
        if (progress != null && total == 0) {
            done = progress.optInt("done", 0);
            total = progress.optInt("total", 0);
        }
        return new Job(id, videoId, url, title, language, sourceType, status, error,
                analysisMessage, voice, rate, duration, chunks, done, total);
    }

    public Health health() throws ApiException {
        JSONObject obj = request("GET", "/api/health", null, 15000);
        boolean groq = obj.optBoolean("groqConfigured", false);
        boolean gemini = obj.optBoolean("geminiConfigured", false);
        return new Health(
                obj.optBoolean("ok", false),
                groq,
                gemini,
                str(obj, "translateProvider"),
                str(obj, "sttProvider"),
                obj.optBoolean("translateConfigured", gemini),
                obj.optBoolean("sttConfigured", groq));
    }

    public Resolved resolve(String title, String artist, double durationSeconds, String source) throws ApiException {
        return resolve(title, artist, durationSeconds, source, "", "");
    }

    public Resolved resolve(String title, String artist, double durationSeconds, String source,
                            String mediaId, String mediaUri) throws ApiException {
        try {
            JSONObject body = new JSONObject();
            body.put("title", title == null ? "" : title);
            body.put("artist", artist == null ? "" : artist);
            body.put("duration", durationSeconds);
            body.put("source", source == null ? "youtube" : source);
            // Mỗi provider dùng ID/URI này theo cách riêng (TikTok dựng link m.tiktok, YouTube bỏ qua tìm kiếm...).
            if (mediaId != null && !mediaId.isEmpty()) body.put("mediaId", mediaId);
            if (mediaUri != null && !mediaUri.isEmpty()) body.put("mediaUri", mediaUri);
            JSONObject obj = request("POST", "/api/jobs/resolve", body, 90000);
            return new Resolved(str(obj, "videoId"), str(obj, "url"), str(obj, "title"),
                    str(obj, "channel"), obj.optDouble("duration", durationSeconds));
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(500, "Không tạo được yêu cầu nhận diện video.");
        }
    }

    public Job createJob(String url, String voice, double rate) throws ApiException {
        try {
            JSONObject body = new JSONObject();
            body.put("url", url);
            body.put("voice", voice);
            body.put("rate", rate);
            JSONObject obj = request("POST", "/api/jobs", body, 180000);
            JSONObject job = obj.optJSONObject("job");
            if (job == null) throw new ApiException(502, "Máy chủ không trả về tác vụ lồng tiếng.");
            return parseJob(job);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(500, "Không tạo được yêu cầu lồng tiếng.");
        }
    }

    public Job getJob(String jobId) throws ApiException {
        JSONObject obj = request("GET", "/api/jobs/" + encode(jobId), null, 30000);
        JSONObject job = obj.optJSONObject("job");
        if (job == null) throw new ApiException(502, "Máy chủ không trả về tác vụ.");
        return parseJob(job);
    }

    public Job changeVoice(String jobId, String voice, double rate) throws ApiException {
        try {
            JSONObject body = new JSONObject();
            body.put("voice", voice);
            body.put("rate", rate);
            JSONObject obj = request("POST", "/api/jobs/" + encode(jobId) + "/voice", body, 60000);
            JSONObject job = obj.optJSONObject("job");
            if (job == null) throw new ApiException(502, "Máy chủ không trả về tác vụ.");
            return parseJob(job);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(500, "Không đổi được giọng đọc.");
        }
    }

    public void requestPriority(String jobId, int index) throws ApiException {
        try {
            JSONObject body = new JSONObject();
            body.put("index", index);
            request("POST", "/api/jobs/" + encode(jobId) + "/priority", body, 30000);
        } catch (ApiException e) {
            // 409/202 đều không phải lỗi nghiêm trọng
            if (e.status == 0) throw e;
        } catch (Exception ignored) {
        }
    }

    public Job retryChunk(String jobId, int index) throws ApiException {
        try {
            JSONObject body = new JSONObject();
            body.put("index", index);
            JSONObject obj = request("POST", "/api/jobs/" + encode(jobId) + "/retry", body, 30000);
            JSONObject job = obj.optJSONObject("job");
            return job != null ? parseJob(job) : null;
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(500, "Không thử lại được đoạn này.");
        }
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value == null ? "" : value, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return value == null ? "" : value;
        }
    }

    public File downloadChunk(String jobId, int index, File dest) throws ApiException {
        HttpURLConnection conn = null;
        File tmp = new File(dest.getParentFile(), dest.getName() + ".part");
        try {
            URL url = new URL(base + "/api/jobs/" + encode(jobId) + "/chunks/" + index + "/audio");
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(90000);
            int status = conn.getResponseCode();
            if (status != 200) {
                String message = "Không tải được audio đoạn " + (index + 1) + " (HTTP " + status + ").";
                try {
                    String raw = readAll(conn.getErrorStream());
                    if (raw != null && !raw.isEmpty()) {
                        JSONObject json = new JSONObject(raw);
                        String err = str(json, "error");
                        if (!err.isEmpty()) message = err;
                    }
                } catch (Exception ignored) {
                }
                throw new ApiException(status, message);
            }
            File parent = dest.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buffer = new byte[16384];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                out.flush();
            }
            if (dest.exists()) dest.delete();
            if (!tmp.renameTo(dest)) {
                throw new IOException("Không ghi được file audio.");
            }
            return dest;
        } catch (ApiException e) {
            if (tmp.exists()) tmp.delete();
            throw e;
        } catch (Exception e) {
            if (tmp.exists()) tmp.delete();
            throw new ApiException(0, "Không tải được audio lồng tiếng. Kiểm tra kết nối mạng nhé.");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
