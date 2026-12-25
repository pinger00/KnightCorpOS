// El intermediario sin red de la app KnightCorp OS (sw-prex.js). Solo dentro de la app (puente PrexAndroid) y con
// «Prepara auto sin red» encendido; si no, se quita el que hubiera, y la página funciona exactamente como antes.
(function () {
    "use strict";
    const sw = navigator.serviceWorker;
    if (!sw || location.hostname === "appassets.androidplatform.net") return;
    const bridge = window.PrexAndroid;
    let on = false;
    try { on = !!(bridge && bridge.offlineMode && bridge.offlineMode()); } catch (_) { on = false; }
    if (!on) {
        sw.getRegistrations().then((rs) => rs.forEach((r) => r.unregister())).catch(() => {});
        return;
    }
    // PREX contesta o no: la app escucha «prepara auto» por su cuenta mientras no; el resto de la página lo mira aquí.
    const estado = (valor) => {
        window.prexSinRed = valor;
        try { bridge.sinRed && bridge.sinRed(valor); } catch (_) {}
        window.dispatchEvent(new CustomEvent("prex-sin-red", { detail: valor }));
    };
    sw.addEventListener("message", (e) => { if (e.data && typeof e.data.prexSinRed === "boolean") estado(e.data.prexSinRed); });
    sw.register("/sw-prex.js", { scope: "/" }).catch((e) => console.warn("Intermediario sin red no instalado:", e));
    sw.ready.then((r) => { if (r.active) r.active.postMessage({ prexEstado: 1 }); }).catch(() => {});
})();

(function () {
    "use strict";

    function currentLanguage() {
        const savedLanguage = localStorage.getItem("prex_conversation_language");
        if (["es", "ca"].includes(savedLanguage)) return savedLanguage;
        return window.PREX_DEFAULT_LANGUAGE === "ca" ? "ca" : "es";
    }

    const texts = {
        es: {
            initial: "INICIANDO SISTEMAS",
            checkPrimary: "COMPROBANDO SISTEMAS PRIMARIOS",
            activateTop: "ACTIVANDO CIRCUITOS SUPERIORES",
            centralPower: "ENERGIZANDO CONTROL CENTRAL",
            activateSensors: "ACTIVANDO SENSORES",
            checkPropulsion: "COMPROBANDO PROPULSION",
            activateVoicebox: "ACTIVANDO VOICEBOX",
            tapForSound: "TOCA PARA INICIAR CON SONIDO",
            checkingSystems: "COMPROBANDO SISTEMAS",
        },
        ca: {
            initial: "INICIANT SISTEMES",
            checkPrimary: "COMPROVANT SISTEMES PRIMARIS",
            activateTop: "ACTIVANT CIRCUITS SUPERIORS",
            centralPower: "ENERGITZANT CONTROL CENTRAL",
            activateSensors: "ACTIVANT SENSORS",
            checkPropulsion: "COMPROVANT PROPULSIO",
            activateVoicebox: "ACTIVANT VOICEBOX",
            tapForSound: "TOCA PER INICIAR AMB SO",
            checkingSystems: "COMPROVANT SISTEMES",
        },
    };

    function startupText() {
        return texts[currentLanguage()] || texts.es;
    }

    function beginStartup() {
        const status = document.getElementById("startup-status");
        const allButtons = Array.from(document.querySelectorAll(".button"));
        const leds = Array.from(document.querySelectorAll(".led"));
        let text = startupText();
        status.textContent = text.initial;
        let bootFinished = false;
        let systemsReady = false;
        let finishing = false;

        function playEffect(url, volume = 0.45) {
            const audio = new Audio(url);
            audio.volume = volume;
            audio.play().catch(() => {});
            return audio;
        }

        // Keep the original dark boot screen visible before the dashboard wakes.
        const stages = [
            [2000, "POWER ON · SYSTEM 2000", []],
            [2450, "activateTop", ["btn-alt", "useMicrophone"]],
            [2900, "checkPrimary", ["btn-oil-press", "selectMP3"]],
            [3350, "centralPower", ["btn-oil-temp", "btn-acc"]],
            [3800, "activateSensors", ["btn-egt", "btn-radar"]],
            [4250, "checkPropulsion", ["btn-fuel", "btn-mpi"]],
            [4700, "NORMAL CRUISE", ["btn-normal-cruise"]],
        ];

        function startVisualSequence() {
            document.body.classList.remove("prex-needs-audio");
            stages.forEach(([delay, label, ids], stageIndex) => setTimeout(() => {
                text = startupText();
                status.textContent = text[label] || label;
                if (stageIndex === 0) document.body.classList.add("prex-dashboard-awake");
                ids.forEach(id => document.getElementById(id)?.classList.add("boot-lit"));
                if (stageIndex > 0) playEffect("/audio/K1.mp3", 0.32);
            }, delay));

            // The three Voicebox columns rise together after the tell-tales.
            setTimeout(() => {
                text = startupText();
                status.textContent = text.activateVoicebox;
                const rows = Math.max(1, ...leds.map(led => Array.from(led.parentElement.children).indexOf(led) + 1));
                let row = 0;
                const voiceRise = setInterval(() => {
                    leds.forEach(led => {
                        const index = Array.from(led.parentElement.children).indexOf(led);
                        if (index <= row) led.classList.add("boot-lit");
                    });
                    if (row % 4 === 0) playEffect("/audio/K1.mp3", 0.22);
                    row += 1;
                    if (row >= rows) {
                        clearInterval(voiceRise);
                        bootFinished = true;
                        maybeFinish();
                    }
                }, 55);
            }, 5100);
        }

        const startupSound = new Audio("/audio/sonido_ordenador.mp3");
        startupSound.volume = 0.48;
        // Chromium 156 rejects play() with AbortError for an Audio() outside the page even when it plays:
        // believe the element, or the boot asked for a tap and then played the sound twice.
        const startupPlay = startupSound.play().catch((error) => {
            if (!error || error.name !== "AbortError") throw error;
            return new Promise((resolve, reject) => setTimeout(() => (startupSound.paused ? reject(error) : resolve()), 300));
        });
        startupPlay.then(startVisualSequence).catch(() => {
            document.body.classList.add("prex-needs-audio");
            text = startupText();
            status.textContent = text.tapForSound;
            document.addEventListener("pointerdown", () => {
                startupSound.play().catch(() => {});
                window.PrexRealtime?.unlockLocalAudio?.().catch(() => {});
                startVisualSequence();
            }, { once: true });
        });

        const components = [
            { es: "Voz", ca: "Veu", url: "/api/local-tts/status?profile=prex" },
            { es: "Modelo de conversación", ca: "Model de conversa", url: "/api/lmstudio/status" },
            { es: "Reconocimiento de voz", ca: "Reconeixement de veu", url: "/api/local-stt/status?provider=local" },
            { es: "Guardián", ca: "Guardià", url: "/guardian/api/health" },
        ];

        async function component(item) {
            const controller = new AbortController();
            const timer = setTimeout(() => controller.abort(), 8000);
            const ca = currentLanguage() === "ca";
            let reason;
            try {
                const response = await fetch(item.url, { cache: "no-store", signal: controller.signal });
                if (!response.ok) {
                    reason = response.status === 401 || response.status === 403
                        ? (ca ? "cal iniciar sessió" : "requiere iniciar sesión") : `HTTP ${response.status}`;
                } else {
                    const payload = await response.json();
                    if (payload.ok === true) return { item, ok: true };
                    reason = item.url.includes("lmstudio")
                        ? (ca ? "cap model disponible" : "ningún modelo disponible")
                        : (ca ? "no disponible" : "no disponible");
                }
            } catch (error) {
                reason = error.name === "AbortError"
                    ? (ca ? "temps d’espera esgotat" : "tiempo de espera agotado")
                    : (ca ? "error de connexió o resposta invàlida" : "error de conexión o respuesta inválida");
            } finally {
                clearTimeout(timer);
            }
            return { item, ok: false, reason };
        }

        async function watchSystems() {
            const deadline = performance.now() + 300000;
            while (performance.now() < deadline) {
                const states = await Promise.all(components.map(component));
                const ready = states.filter(state => state.ok).length;
                if (ready === 4) {
                    systemsReady = true;
                    maybeFinish();
                    return;
                }
                if (bootFinished) {
                    const language = currentLanguage();
                    const pending = states.filter(state => !state.ok)
                        .map(state => `${state.item[language]}: ${state.reason}`).join(" · ");
                    status.textContent = `${startupText().checkingSystems} · ${ready}/4 · ${pending}`;
                }
                await new Promise(resolve => setTimeout(resolve, 650));
            }
            systemsReady = true;
            maybeFinish();
        }

        async function maybeFinish() {
            if (finishing || !bootFinished || !systemsReady) return;
            finishing = true;
            status.textContent = "";
            const scanner = new Audio("/audio/Scanner.wav");
            scanner.volume = 0.45;
            scanner.play().catch(() => {});
            await new Promise(resolve => setTimeout(resolve, 1700));
            await new Promise(resolve => setTimeout(resolve, 500));
            allButtons.forEach(button => button.classList.remove("boot-lit"));
            leds.forEach(led => led.classList.remove("boot-lit"));
            document.body.classList.remove("prex-booting", "prex-dashboard-awake", "prex-needs-audio");
            document.body.classList.add("prex-ready");
        }

        watchSystems();
    }

    if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", beginStartup);
    else beginStartup();
})();
