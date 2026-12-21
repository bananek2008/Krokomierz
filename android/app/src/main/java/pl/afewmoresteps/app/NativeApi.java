package pl.afewmoresteps.app;

import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public final class NativeApi {
    public static final String BASE_URL = "https://br-muddy-sound-bgh2sdw5-afmsnative.compute.c-9.eu-central-1.aws.neon.tech";
    public static final String RESET_URL = "https://br-muddy-sound-bgh2sdw5-afmsreset.compute.c-9.eu-central-1.aws.neon.tech";
    public static final String UI_EDITOR_URL = "https://br-muddy-sound-bgh2sdw5-afmsui.compute.c-9.eu-central-1.aws.neon.tech";
    private NativeApi() {}

    public static JSONObject request(String path, String method, JSONObject body, String token) throws Exception {
        return requestAt(BASE_URL, path, method, body, token);
    }

    public static JSONObject requestAt(String baseUrl, String path, String method, JSONObject body, String token) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(baseUrl + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setRequestProperty("Accept", "application/json");
        if (token != null && !token.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + token);
        if (body != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream out = c.getOutputStream()) {
                out.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
        }
        try {
            int status = c.getResponseCode();
            InputStream input = status >= 400 ? c.getErrorStream() : c.getInputStream();
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            if (input != null) {
                byte[] chunk = new byte[4096];
                int n;
                while ((n = input.read(chunk)) != -1) buffer.write(chunk, 0, n);
                input.close();
            }
            JSONObject response = new JSONObject(buffer.toString(StandardCharsets.UTF_8));
            if (status >= 400) throw new Exception(response.optString("error", "Błąd serwera (" + status + ")"));
            return response;
        } finally {
            c.disconnect();
        }
    }
}
