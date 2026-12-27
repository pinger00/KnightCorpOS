// Shared transport recovery. Only safe reads may be repeated automatically.
(function () {
    "use strict";
    const original = window.fetch.bind(window);
    const gateway = new Set([502, 503, 504, 520, 521, 522, 523, 524, 530]);
    const say = text => { try { window.prexNotice?.(text); } catch (_) {} };
    window.fetch = async function (input, init) {
        let url;
        try { url = new URL(typeof input === "string" || input instanceof URL ? input : input.url, window.location.href); }
        catch (_) { return original(input, init); }
        if (url.origin !== window.location.origin) return original(input, init);
        const method = String(init?.method || input?.method || "GET").toUpperCase();
        const safe = method === "GET" || method === "HEAD";
        // Preserve long-running speech/actions and their original cancellation exactly.
        if (!safe) return original(input, init);
        const callerSignal = init?.signal || input?.signal;
        // On older engines preserve the caller's signal rather than breaking
        // cancellation of the response body after fetch resolves its headers.
        if (callerSignal && (typeof AbortSignal === "undefined" || !AbortSignal.any)) return original(input, init);
        const controller = new AbortController();
        const signal = callerSignal ? AbortSignal.any([callerSignal, controller.signal]) : controller.signal;
        const timer = setTimeout(() => controller.abort(new DOMException("PREX: tiempo de espera agotado", "TimeoutError")), 60000);
        let retried = false;
        const wait = () => new Promise((resolve, reject) => {
            const cancelled = () => { clearTimeout(id); reject(signal.reason); };
            const id = setTimeout(() => { signal.removeEventListener("abort", cancelled); resolve(); }, 2000);
            if (signal.aborted) cancelled();
            else signal.addEventListener("abort", cancelled, { once: true });
        });
        try {
            while (true) {
                if (signal.aborted) throw signal.reason;
                try {
                    const response = await original(input, { ...init, signal: signal });
                    const tunnelError = gateway.has(response.status) && !(response.headers.get("content-type") || "").toLowerCase().includes("json");
                    if (!safe || !tunnelError) {
                        if (retried && response.ok) say(`${(window.PREX_NOMBRE || "PREX").toUpperCase()} DE NUEVO EN LÍNEA`);
                        return response;
                    }
                    // Release the discarded response before the next attempt.
                    try { await response.body?.cancel(); } catch (_) {}
                } catch (error) {
                    if (signal.aborted || !safe) throw error;
                }
                retried = true;
                say(`SIN CONEXIÓN CON ${(window.PREX_NOMBRE || "PREX").toUpperCase()}…`);
                await wait();
            }
        } finally {
            clearTimeout(timer);
        }
    };
})();
