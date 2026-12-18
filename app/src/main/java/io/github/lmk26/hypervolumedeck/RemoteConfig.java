package io.github.lmk26.hypervolumedeck;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** 读取 GitHub 仓库中的远程配置（config.json）。 */
final class RemoteConfig {
    private static final String CONFIG_URL =
            "https://raw.githubusercontent.com/lmk26/HyperVolumeDeck/HEAD/config.json";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    interface UrlCallback {
        void onResult(String url, String error);
    }

    private RemoteConfig() {
    }

    static void fetchFeedbackUrl(UrlCallback callback) {
        Thread thread = new Thread(() -> {
            String feedbackUrl = null;
            String error = null;
            try {
                HttpURLConnection connection = (HttpURLConnection) new URL(CONFIG_URL).openConnection();
                connection.setConnectTimeout(10_000);
                connection.setReadTimeout(15_000);
                connection.setRequestMethod("GET");
                connection.setRequestProperty("Accept", "application/json");
                connection.setRequestProperty("User-Agent", "HyperVolumeDeck");
                try {
                    int code = connection.getResponseCode();
                    if (code < 200 || code > 299) {
                        throw new IllegalStateException("HTTP " + code);
                    }
                    StringBuilder body = new StringBuilder();
                    try (BufferedReader reader = new BufferedReader(
                            new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            body.append(line);
                        }
                    }
                    JSONObject json = new JSONObject(body.toString());
                    String value = json.optString("feedbackUrl", "").trim();
                    if (!isHttpUrl(value)) {
                        throw new IllegalStateException("Invalid feedbackUrl");
                    }
                    feedbackUrl = value;
                } finally {
                    connection.disconnect();
                }
            } catch (Throwable throwable) {
                error = throwable.getMessage() == null
                        ? throwable.getClass().getSimpleName()
                        : throwable.getMessage();
            }
            String result = feedbackUrl;
            String failure = error;
            MAIN.post(() -> callback.onResult(result, failure));
        }, "HyperVolumeDeck-config");
        thread.setDaemon(true);
        thread.start();
    }

    private static boolean isHttpUrl(String value) {
        return value.startsWith("https://") || value.startsWith("http://");
    }
}
