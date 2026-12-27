(() => {
    const $ = id => document.getElementById(id);
    const [status, counter, send, receive, form, native] = ["status", "counter", "send", "receive", "join", "native"].map($);
    const tell = message => { status.textContent = message; };
    const pause = ms => new Promise(resolve => setTimeout(resolve, ms));
    let peer, pulseTimer, lastPulse = 0, phoneAddress;

    async function signal(code, sdp) {
        const response = await fetch("/api/wifi-probe" + (code ? "?code=" + encodeURIComponent(code) : ""), {
            cache: "no-store",
            ...(sdp === undefined ? {} : {
                method: "POST",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({ sdp }),
            }),
        });
        const result = await response.json();
        if (!response.ok) throw new Error(result.error || "No se pudo enlazar.");
        return result;
    }

    function makePeer() {
        peer = new RTCPeerConnection({ iceServers: [] });
        peer.addEventListener("connectionstatechange", () => {
            if (peer.connectionState === "failed") tell("El navegador no consiguió establecer la conexión directa.");
            if (peer.connectionState === "disconnected") tell("Conexión directa interrumpida.");
        });
        return peer;
    }

    async function gather(pc, description, device) {
        tell(device + " · buscando una dirección Wi-Fi…");
        await pc.setLocalDescription(description);
        const deadline = performance.now() + 20000;
        let firstHostAt;
        while (true) {
            const now = performance.now();
            const sdp = pc.localDescription.sdp;
            const hasHost = /^a=candidate:.* typ host(?: |\r?$)/m.test(sdp);
            const complete = pc.iceGatheringState === "complete";
            if (hasHost) {
                if (firstHostAt === undefined) firstHostAt = now;
                // Some browsers provide usable addresses before announcing completion.
                if (complete || now >= firstHostAt + 750 || now >= deadline) return sdp;
            }
            if (complete) throw new Error(device + " · el navegador terminó la búsqueda sin ofrecer una dirección local.");
            if (now >= deadline) throw new Error(device + " · 20 s sin recibir una dirección local del navegador (" + pc.iceGatheringState + ").");
            await pause(150);
        }
    }

    function showPulses(channel) {
        channel.onmessage = ({ data }) => {
            if (!/^\d{1,10}$/.test(data)) return;
            lastPulse = performance.now();
            counter.textContent = data;
            tell("Recibiendo por conexión directa" + (phoneAddress ? " desde " + phoneAddress : "") + ". Ya puedes cortar los datos móviles.");
        };
        pulseTimer = setInterval(() => {
            if (lastPulse && performance.now() - lastPulse > 2000) tell("Sin pulsos nuevos desde hace más de 2 s.");
        }, 500);
    }

    async function startSender() {
        const pc = makePeer();
        const channel = pc.createDataChannel("prex-pulses", { ordered: false, maxRetransmits: 0 });
        channel.onopen = () => {
            tell("Enviando al Tesla por conexión directa. Mantén abierta esta página.");
            let pulse = 0;
            pulseTimer = setInterval(() => {
                if (channel.readyState === "open" && channel.bufferedAmount < 1024) channel.send(String(++pulse));
            }, 250);
        };
        channel.onclose = () => clearInterval(pulseTimer);
        const { code } = await signal("", await gather(pc, await pc.createOffer(), "Teléfono"));
        counter.textContent = code;
        tell("Introduce el código en el Tesla. Caduca en dos minutos.");
        const expires = performance.now() + 120000;
        while (performance.now() < expires) {
            const { answer } = await signal(code);
            if (answer) {
                tell("Estableciendo la conexión directa…");
                await pc.setRemoteDescription({ type: "answer", sdp: answer });
                return;
            }
            await pause(1000);
        }
        throw new Error("El código ha caducado.");
    }

    async function startReceiver(code) {
        const pc = makePeer();
        pc.ondatachannel = ({ channel }) => showPulses(channel);
        const { offer } = await signal(code);
        if (!offer) throw new Error("Abre la prueba en otro navegador con su propia sesión PREX.");
        await pc.setRemoteDescription({ type: "offer", sdp: offer });
        await signal(code, await gather(pc, await pc.createAnswer(), "Tesla"));
        tell("Esperando el primer pulso directo…");
    }

    async function startNative() {
        const pc = makePeer();
        const channel = pc.createDataChannel("prex-pulses", { ordered: false, maxRetransmits: 0 });
        const sdp = await gather(pc, await pc.createOffer(), "Tesla");
        const response = await fetch("/api/wifi-probe/native", {
            method: "POST", cache: "no-store",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ sdp }),
        });
        const result = await response.json();
        if (!response.ok) throw new Error(result.error || "PREX no pudo iniciar la prueba.");
        phoneAddress = result.ip;
        showPulses(channel);
        tell("Conectando por Wi-Fi a " + phoneAddress + "…");
        await pc.setRemoteDescription({ type: "answer", sdp: result.sdp });
    }

    async function run(task) {
        send.disabled = receive.disabled = native.disabled = true;
        counter.textContent = "—";
        tell("Preparando la conexión…");
        try { await task(); }
        catch (error) {
            if (peer) peer.close();
            peer = null;
            send.disabled = receive.disabled = native.disabled = false;
            tell(error.message || "No se pudo iniciar la prueba.");
        }
    }

    native.addEventListener("click", () => run(startNative));
    send.addEventListener("click", () => run(startSender));
    form.addEventListener("submit", event => {
        event.preventDefault();
        if (!receive.disabled) run(() => startReceiver($("code").value.trim().toLowerCase()));
    });
    window.addEventListener("pagehide", () => {
        clearInterval(pulseTimer);
        if (peer) peer.close();
    });

    fetch("/api/auth/status", { cache: "no-store" }).then(response => response.json()).then(auth => {
        if (!auth.authenticated) {
            $("login").hidden = false;
            tell("Falta autorizar este navegador.");
        } else if (typeof RTCPeerConnection !== "function") {
            tell("Este navegador no admite WebRTC para esta página.");
        } else {
            send.disabled = receive.disabled = native.disabled = false;
            tell("Pulsa «Tesla · probar directo con PREX».");
        }
    }).catch(() => tell("No se pudo comprobar la sesión de PREX."));
})();
