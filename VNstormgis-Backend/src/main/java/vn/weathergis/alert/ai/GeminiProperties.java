package vn.weathergis.alert.ai;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("weathergis.ai.gemini")
public class GeminiProperties {
    private boolean enabled;
    private String deepseekApiKey = "";
    private String deepseekModel = "deepseek-flash";

    public boolean usesDeepSeek() {
        return deepseekApiKey != null && !deepseekApiKey.isBlank();
    }

    public void setDeepseekApiKey(String key) {
        this.deepseekApiKey = key;
    }

    public void setDeepseekModel(String model) {
        this.deepseekModel = model;
    }

    private String apiKey = "";
    private String model = "";
    private String baseUrl = "https://generativelanguage.googleapis.com";
    private Duration connectTimeout = Duration.ofSeconds(3);
    private Duration requestTimeout = Duration.ofSeconds(5);
    private int maxOutputTokens = 1024;
    private int maxResponseBytes = 65536;

    public void validate() {
        if (!isEnabled()) return;
        URI uri;
        try {
            uri = URI.create(getBaseUrl());
        } catch (RuntimeException e) {
            throw new IllegalStateException("Invalid Gemini base URL");
        }
        boolean loopback =
                "localhost".equals(uri.getHost())
                        || "127.0.0.1".equals(uri.getHost())
                        || "::1".equals(uri.getHost());
        if (getApiKey() == null
                || getApiKey().isBlank()
                || getModel() == null
                || !getModel().matches("[A-Za-z0-9._-]+")
                || uri.getHost() == null
                || uri.getUserInfo() != null
                || uri.getQuery() != null
                || uri.getFragment() != null
                || !("https".equals(uri.getScheme())
                        || ("http".equals(uri.getScheme()) && loopback))
                || connectTimeout == null
                || connectTimeout.isZero()
                || connectTimeout.isNegative()
                || requestTimeout == null
                || requestTimeout.isZero()
                || requestTimeout.isNegative()
                || requestTimeout.compareTo(Duration.ofSeconds(5)) > 0
                || connectTimeout.compareTo(requestTimeout) > 0
                || connectTimeout.toMillis() < 1
                || maxOutputTokens <= 0
                || maxResponseBytes <= 0) {
            throw new IllegalStateException(
                    "Invalid Gemini configuration (key, model, URL, timeout or limits)");
        }
    }

    public boolean isEnabled() {
        return usesDeepSeek() || enabled;
    }

    public void setEnabled(boolean v) {
        enabled = v;
    }

    public String getApiKey() {
        return usesDeepSeek() ? deepseekApiKey : apiKey;
    }

    public void setApiKey(String v) {
        apiKey = v;
    }

    public String getModel() {
        return usesDeepSeek() ? deepseekModel : model;
    }

    public void setModel(String v) {
        model = v;
    }

    public String getBaseUrl() {
        return usesDeepSeek() ? "https://api.deepseek.com" : baseUrl;
    }

    public void setBaseUrl(String v) {
        baseUrl = v;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration v) {
        connectTimeout = v;
    }

    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration v) {
        requestTimeout = v;
    }

    public int getMaxOutputTokens() {
        return maxOutputTokens;
    }

    public void setMaxOutputTokens(int v) {
        maxOutputTokens = v;
    }

    public int getMaxResponseBytes() {
        return maxResponseBytes;
    }

    public void setMaxResponseBytes(int v) {
        maxResponseBytes = v;
    }
}
