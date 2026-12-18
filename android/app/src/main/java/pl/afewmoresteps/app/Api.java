package pl.afewmoresteps.app;

import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public final class Api {
    // Set during the release build after deploying the Neon Function.
    public static String BASE_URL = "https://br-muddy-sound-bgh2sdw5-afmsapi.compute.c-9.eu-central-1.aws.neon.tech";
    private Api() {}
    public static JSONObject request(String path, String method, JSONObject body, String token) throws Exception {
        if (BASE_URL.contains("NOT_CONFIGURED")) throw new IllegalStateException("Serwer aplikacji nie został jeszcze skonfigurowany.");
        HttpURLConnection c = (HttpURLConnection) new URL(BASE_URL + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(12000);
        c.setReadTimeout(12000);
        c.setRequestProperty("Accept", "application/json");
        if (token != null && !token.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + token);
        if (body != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream out = c.getOutputStream()) { out.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
        }
        int status = c.getResponseCode();
        InputStream input = status >= 400 ? c.getErrorStream() : c.getInputStream();
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        if (input != null) { byte[] chunk = new byte[4096]; int n; while ((n = input.read(chunk)) != -1) buffer.write(chunk, 0, n); input.close(); }
        c.disconnect();
        JSONObject response = new JSONObject(buffer.toString(StandardCharsets.UTF_8));
        if (status >= 400) throw new Exception(response.optString("error", "Błąd połączenia (" + status + ")"));
        return response;
    }
}
