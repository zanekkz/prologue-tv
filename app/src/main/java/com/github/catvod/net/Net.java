package com.github.catvod.net;

import java.io.IOException;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Minimal synchronous HTTP host ABI. No TVBox Runtime, Activity, WebView or shared cookies. */
public final class Net implements AutoCloseable {
    private final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS).build();
    private final Set<Call> calls = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private volatile boolean closed;

    public String get(String url) { return get(url, Collections.emptyMap()); }
    public String get(String url, int timeout) { return execute(url, Collections.emptyMap(), timeout); }
    public String get(String url, Map<String, String> headers) { return execute(url, headers, 30000); }

    private String execute(String url, Map<String, String> headers, int timeout) {
        if (closed) throw new IllegalStateException("Spider network closed");
        Request.Builder builder = new Request.Builder().url(url);
        if (headers != null) for (Map.Entry<String, String> entry : headers.entrySet()) builder.header(entry.getKey(), entry.getValue());
        Call call = client.newCall(builder.build());
        call.timeout().timeout(timeout > 0 ? Math.min(timeout, 30000) : 30000, TimeUnit.MILLISECONDS);
        calls.add(call);
        try {
            if (closed) call.cancel();
            return SourceRequest.execute(call, () -> {
                try (Response response = call.execute()) {
                    if (response.body() == null) throw new IOException("Empty HTTP body");
                    // Matches FongMi Net.get: return text even on non-2xx; caller parses it.
                    return response.body().string();
                }
            });
        } catch (RuntimeException error) { throw error; }
        catch (Exception error) { throw new IllegalStateException("Spider HTTP failed", error); }
        finally { calls.remove(call); }
    }
    @Override public void close() { closed = true; for (Call call : calls) call.cancel(); }
}
