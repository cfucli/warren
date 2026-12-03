package cfucli.warren.wormhole;

import module java.base;

/** A running send or receive: its code, its outcome, and a way to stop it. */
public final class Transfer {
    final String code;
    final CompletableFuture<Result> future = new CompletableFuture<>();
    final Set<AutoCloseable> resources = ConcurrentHashMap.newKeySet();
    volatile Thread worker;
    volatile boolean cancelled;

    Transfer(String code) { this.code = code; }

    public String code() { return code; }

    public CompletableFuture<Result> future() { return future; }

    /** Waits for the transfer to finish and returns what it did, or throws why it failed. */
    public Result await() throws WormholeException, InterruptedException {
        try {
            return future.get();
        } catch (CancellationException e) {
            throw new WormholeException("cancelled");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof WormholeException we) throw we;
            var c = e.getCause();
            throw new WormholeException(c.getMessage() == null ? c.toString() : c.getMessage(), c);
        }
    }

    public void cancel() {
        cancelled = true;
        closeAll();
        var w = worker;
        if (w != null) w.interrupt();
        future.cancel(false);
    }

    public boolean cancelled() { return cancelled; }

    <T extends AutoCloseable> T track(T resource) {
        resources.add(resource);
        if (cancelled) closeAll();
        return resource;
    }

    void closeAll() {
        for (var r : resources) {
            try { r.close(); } catch (Exception ignored) {}
        }
    }

    interface Work { Result run() throws Exception; }

    Transfer start(Work work) {
        // a platform thread: it streams over sockets, see JDK-8334574 (virtual-thread socket writes stalling on Windows)
        worker = Thread.ofPlatform().daemon().name("wormhole " + code).start(() -> {
            try {
                future.complete(work.run());
            } catch (Throwable e) {
                future.completeExceptionally(cancelled ? new CancellationException("cancelled") : e);
            } finally {
                closeAll();
            }
        });
        return this;
    }
}
