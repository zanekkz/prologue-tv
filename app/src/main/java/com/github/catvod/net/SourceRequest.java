package com.github.catvod.net;

import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import okhttp3.Call;

/** Links a synchronous source operation to the cancellation of its coroutine. */
public final class SourceRequest {
    private static final ThreadLocal<SourceRequest> CURRENT = new ThreadLocal<>();
    private boolean cancelled;
    private Call active;

    public <T> T run(Callable<T> block) throws Exception {
        SourceRequest previous = CURRENT.get();
        CURRENT.set(this);
        try {
            checkActive();
            return block.call();
        } finally {
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
        }
    }

    public synchronized void cancel() {
        cancelled = true;
        if (active != null) active.cancel();
    }

    public static void checkActive() {
        SourceRequest request = CURRENT.get();
        if (request == null) return;
        synchronized (request) {
            if (request.cancelled) throw new CancellationException("Source operation cancelled");
        }
    }

    public static <T> T execute(Call call, Callable<T> read) throws Exception {
        SourceRequest request = CURRENT.get();
        if (request == null) return read.call();
        synchronized (request) {
            checkActive();
            request.active = call;
        }
        try {
            return read.call();
        } finally {
            synchronized (request) {
                request.active = null;
                checkActive();
            }
        }
    }
}
