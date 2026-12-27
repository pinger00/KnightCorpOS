(function () {
    "use strict";


    const REALTIME_VOICES = [
        "alloy", "ash", "ballad", "coral", "echo",
        "sage", "shimmer", "verse", "marin", "cedar",
    ];
    const VOICE_STORAGE_KEY = "prex_realtime_voice";
    const LOCAL_MODE_STORAGE_KEY = "prex_local_voice_enabled";
    const LOCAL_PROFILE_STORAGE_KEY = "prex_local_voice_profile";
    const LOCAL_PROFILES = ["prex", "kitt", "karr"];
    const BRAIN_STORAGE_KEY = "prex_brain_mode";
    const STT_STORAGE_KEY = "prex_stt_provider";
    const LANGUAGE_STORAGE_KEY = "prex_conversation_language";
    const LANGUAGE_DEFAULT_SEEN_KEY = "prex_conversation_language_default_seen";
    const CONVERSATION_LANGUAGES = ["es", "en"];   // the server adds the rest (app/idiomas/)
    const LANGUAGE_NAMES = { es: { boton: "CASTELLANO", activado: "Castellano activado." }, en: { boton: "ENGLISH", activado: "English activated." } };
    const DEFAULT_LANGUAGE = CONVERSATION_LANGUAGES.includes(window.PREX_DEFAULT_LANGUAGE)
        ? window.PREX_DEFAULT_LANGUAGE
        : "es";
    const DEBUG_STORAGE_KEY = "prex_voice_debug";
    const STT_PROVIDERS = ["openai", "local", "lmstudio"];
    const KINECT_LED_BY_STATE = {
        idle: "green",
        connecting: "yellow",
        listening: "blink_green",
        transcribing: "yellow",
        thinking: "yellow",
        synthesizing: "blink_red_yellow",
        speaking: "blink_red_yellow",
        error: "red",
        off: "off",
    };

    function showVoiceLabel(voice) {
        let label = document.getElementById("prex-realtime-voice-label");
        if (!label) {
            label = document.createElement("div");
            label.id = "prex-realtime-voice-label";
            Object.assign(label.style, {
                position: "fixed",
                top: "12px",
                left: "50%",
                transform: "translateX(-50%)",
                zIndex: "9999",
                padding: "7px 14px",
                border: "1px solid rgba(255, 220, 40, .85)",
                borderRadius: "5px",
                background: "rgba(0, 0, 0, .82)",
                color: "#ffe228",
                font: "700 14px Arial, sans-serif",
                letterSpacing: "1px",
                pointerEvents: "none",
            });
            document.body.appendChild(label);
        }
        label.textContent = `VOICE: ${voice.toUpperCase()}`;
        label.hidden = false;
        clearTimeout(showVoiceLabel.timer);
        showVoiceLabel.timer = setTimeout(() => { label.hidden = true; }, 3500);
    }

    // El asistente se llama como el coche (app/prex_nombre.py).
    const conNombre = (text) => String(text).replace(/\bPREX\b/g, () => (window.PREX_NOMBRE || "PREX"));

    function showModeLabel(text, isError = false) {
        const enMayusculas = text === String(text).toUpperCase();
        text = enMayusculas ? conNombre(text).toUpperCase() : conNombre(text);
        showVoiceLabel(text);
        const label = document.getElementById("prex-realtime-voice-label");
        if (!label) return;
        label.textContent = text;
        label.style.color = isError ? "#ff3b30" : "#ffe228";
        label.style.borderColor = isError ? "rgba(255, 59, 48, .9)" : "rgba(255, 220, 40, .85)";
    }

    // Quién ha hablado de verdad (lo dice el servidor del móvil): se enseña cuando cambia, y en rojo si no es la elegida.
    let vozAnterior = "";
    function mostrarVoz(response, siempre = false) {
        const quien = response.headers.get("X-Voz");
        if (!quien) return;
        const falla = response.headers.get("X-Voz-Falla");
        const texto = falla ? `${falla} NO PUEDE · HABLA ${quien}` : `VOZ: ${quien}`;
        if (texto === vozAnterior && !siempre) return;
        vozAnterior = texto;
        showModeLabel(texto, !!falla);
    }

    function updatePermanentModeIndicator() {
        // El modo se muestra solo mediante el aviso temporal al cambiar.
        document.getElementById("prex-mode-indicator")?.remove();
    }

    function savePreference(key, value) {
        if (typeof localStorage?.setItem === "function") {
            localStorage.setItem(key, value);
        }
    }

    class PrexRealtimeClient {
        constructor() {
            this.peerConnection = null;
            this.dataChannel = null;
            this.localStream = null;
            this.remoteAudio = null;
            this.audioContext = null;
            this.analyser = null;
            this.localPlaybackContext = null;
            this.localPlaybackAnalyser = null;
            this.animationFrame = null;
            this.visualLevel = 0;
            this.voiceboxLevelState = new Map();
            this.activeSession = false;
            this.connecting = false;
            this.connected = false;
            this.handledToolCalls = new Set();
            this.localTextBuffer = "";
            this.localAudio = null;
            this.localAudioSource = null;
            this.localBufferSource = null;
            this.localMode = localStorage.getItem(LOCAL_MODE_STORAGE_KEY) !== "false";
            const savedProfile = localStorage.getItem(LOCAL_PROFILE_STORAGE_KEY);
            this.localProfile = LOCAL_PROFILES.includes(savedProfile) ? savedProfile : "prex";
            this.calentar();
            this.perfilAPrexPilot();
            const savedSttProvider = localStorage.getItem(STT_STORAGE_KEY);
            this.sttProvider = STT_PROVIDERS.includes(savedSttProvider) ? savedSttProvider : "local";
            // Languages installed on the server; without connection, the two above.
            fetch("/api/idiomas").then(r => r.ok ? r.json() : null).then(d => {
                for (const l of d?.idiomas || []) {
                    LANGUAGE_NAMES[l.codigo] = l;
                    if (!CONVERSATION_LANGUAGES.includes(l.codigo)) CONVERSATION_LANGUAGES.push(l.codigo);
                }
                const chosen = localStorage.getItem(LANGUAGE_STORAGE_KEY);
                const fallback = window.PREX_DEFAULT_LANGUAGE;
                if (CONVERSATION_LANGUAGES.includes(chosen) && chosen !== "es") this.language = chosen;
                if (!["es", "en"].includes(fallback) && CONVERSATION_LANGUAGES.includes(fallback)
                    && localStorage.getItem(LANGUAGE_DEFAULT_SEEN_KEY) !== fallback) {
                    this.language = fallback;
                    savePreference(LANGUAGE_STORAGE_KEY, fallback);
                    savePreference(LANGUAGE_DEFAULT_SEEN_KEY, fallback);
                }
            }).catch(() => {});
            const savedLanguage = localStorage.getItem(LANGUAGE_STORAGE_KEY);
            const defaultLanguageSeen = localStorage.getItem(LANGUAGE_DEFAULT_SEEN_KEY);
            if (CONVERSATION_LANGUAGES.includes(savedLanguage) && defaultLanguageSeen === DEFAULT_LANGUAGE) {
                this.language = savedLanguage;
            } else {
                this.language = DEFAULT_LANGUAGE;
                savePreference(LANGUAGE_STORAGE_KEY, DEFAULT_LANGUAGE);
                savePreference(LANGUAGE_DEFAULT_SEEN_KEY, DEFAULT_LANGUAGE);
            }
            this.debugMode = localStorage.getItem(DEBUG_STORAGE_KEY) === "true";
            this.brainMode = localStorage.getItem(BRAIN_STORAGE_KEY) === "openai" ? "openai" : "lmstudio";
            // A previous ALT + OIL TEMP may have stored OpenAI mode; undo it if this server has no key.
            if (this.brainMode === "openai" || !this.localMode) {
                this.openAIAvailable().then((available) => {
                    if (available) return;
                    this.brainMode = "lmstudio";
                    this.localMode = true;
                    localStorage.setItem(BRAIN_STORAGE_KEY, "lmstudio");
                    localStorage.setItem(LOCAL_MODE_STORAGE_KEY, "true");
                });
            }
            // Never chosen, and OpenAI is the only brain this PREX has: talk to it. Not saved, so a brain added later wins.
            if (localStorage.getItem(BRAIN_STORAGE_KEY) === null) {
                fetch("/api/lmstudio/status", { cache: "no-store" }).then((r) => r.json()).then((status) => {
                    if (status.only_openai !== true) return;
                    this.brainMode = "openai";
                    this.localMode = false;
                }).catch(() => {});
            }
            this.lmHistory = [];
            this.localSessionId = 0;
            this.localTurnAbortController = null;
            this.localCaptureCancel = null;
            this.localPlaybackCancel = null;
            this.localTurnTimer = null;
            this.lmTurnInProgress = false;
            this.localConversationActive = false;
            this.localRecorder = null;
            this.localCaptureStream = null;
            this.localCaptureContext = null;
            this.localCaptureFrame = null;
            this.localTtsAbortController = null;
            this.lastLocalSpeechText = "";
            this.lastLocalSpeechAt = 0;
            const savedVoice = localStorage.getItem(VOICE_STORAGE_KEY);
            this.voice = REALTIME_VOICES.includes(savedVoice) ? savedVoice : null;
            this.kinectLedMode = null;
            this.kinectLedPending = null;
        }

        // Que el servidor vaya calentando el modelo y la voz de este perfil al abrir (o cambiar de perfil). PrexPilot
        // (P30) habla con la voz del perfil activo. La app de PREX se lo pasa por Wi-Fi; sin esa app (o con una
        // anterior a la 1.0.15) no hace nada.
        perfilAPrexPilot() {
            try { window.PrexAndroid?.prexPilotPerfil?.(this.localProfile); } catch (e) { /* sin app */ }
        }

        calentar() {
            setTimeout(() => {
                fetch("/api/calentar", { method: "POST", headers: { "Content-Type": "application/json" },
                    body: JSON.stringify({ profile: this.localProfile, language: this.language || "es" }) }).catch(() => {});
            }, 0);
        }

        async toggle() {
            // Copia sin red de la app (KnightCorp OS). Sin PREX no hay con quién hablar; el móvil ya escucha
            // «prepara auto» por su cuenta (Vosk), así que el altavoz lo dice en vez de pedir el micrófono.
            if (location.hostname === "appassets.androidplatform.net") {
                showModeLabel("SIN RED · DI «PREPARA AUTO»");
                return;
            }
            if (window.prexSinRed === true && this.brainMode !== "lmstudio") {
                showModeLabel("SIN CONEXIÓN CON PREX");
                const perfil = ["prex", "kitt", "karr"].includes(this.localProfile) ? this.localProfile : "prex";
                new Audio(`/static/audio/sin-red/${perfil}.wav`).play().catch(() => {});
                return;
            }
            // This runs directly from the dashboard button gesture. Unlocking here
            // keeps Chromium from suspending local speech while VoxCPM generates it.
            if (this.localMode) await this.unlockLocalAudio();
            if (this.brainMode === "lmstudio") {
                if (this.localConversationActive) {
                    this.stop();
                    showModeLabel("PREX LOCAL DESCONECTADO");
                    return;
                }
                this.localConversationActive = true;
                // Sin PREX se escucha igual y la pregunta se guarda.
                showModeLabel(window.prexSinRed === true ? "SIN CONEXIÓN · HABLA Y TE RESPONDO AL VOLVER" : "PREX LOCAL CONECTADO");
                this.startLMStudioTurn();
                return;
            }
            if (this.connected || this.connecting) {
                this.stop();
                return;
            }
            await this.start();
        }

        async start() {
            if (!window.RTCPeerConnection || !navigator.mediaDevices?.getUserMedia) {
                throw new Error("Este navegador no permite audio WebRTC");
            }
            this.connecting = true;
            this.setButtonState("connecting");
            try {
                this.peerConnection = new RTCPeerConnection();
                this.remoteAudio = document.createElement("audio");
                this.remoteAudio.autoplay = true;
                this.remoteAudio.playsInline = true;
                this.peerConnection.addEventListener("track", (event) => {
                    const stream = event.streams[0];
                    this.remoteAudio.srcObject = stream;
                    this.attachVoiceboxAnalyser(stream);
                    this.remoteAudio.play().catch((error) => {
                        console.warn("PREX: Chrome bloqueo temporalmente el audio", error);
                    });
                });
                this.peerConnection.addEventListener("connectionstatechange", () => {
                    const state = this.peerConnection?.connectionState;
                    if (state === "connected") {
                        this.connected = true;
                        this.connecting = false;
                        this.setButtonState("listening");
                    } else if (["failed", "closed", "disconnected"].includes(state)) {
                        this.stop();
                    }
                });
                this.localStream = await navigator.mediaDevices.getUserMedia({
                    audio: {
                        echoCancellation: true,
                        noiseSuppression: true,
                        autoGainControl: true,
                        channelCount: 1,
                    },
                }).catch((error) => {
                    console.warn('PREX: captura WebRTC con constrainstas falló:', error.name, error.message);
                    return navigator.mediaDevices.getUserMedia({ audio: true });
                });
                this.localStream.getAudioTracks().forEach((track) => {
                    this.peerConnection.addTrack(track, this.localStream);
                    console.info("PREX entrada de audio:", track.label || "dispositivo predeterminado");
                });
                this.dataChannel = this.peerConnection.createDataChannel("oai-events");
                this.dataChannel.addEventListener("message", (event) => {
                    this.handleEvent(JSON.parse(event.data)).catch((error) => {
                        console.error("PREX: error procesando evento Realtime", error);
                    });
                });
                const offer = await this.peerConnection.createOffer();
                await this.peerConnection.setLocalDescription(offer);
                const response = await fetch("/api/realtime/session", {
                    method: "POST",
                    headers: {
                        "Content-Type": "application/sdp",
                        ...(this.voice ? { "X-Prex-Realtime-Voice": this.voice } : {}),
                        "X-Prex-Audio-Mode": this.localMode ? "local" : "cloud",
                        "X-Prex-Personality": this.localProfile,
                        "X-Prex-Language": this.language,
                    },
                    body: offer.sdp,
                });
                if (!response.ok) {
                    let message = "No se pudo iniciar OpenAI Realtime";
                    try {
                        const payload = await response.json();
                        message = payload.error || message;
                    } catch (_) {}
                    throw new Error(message);
                }
                await this.peerConnection.setRemoteDescription({
                    type: "answer",
                    sdp: await response.text(),
                });
            } catch (error) {
                this.stop();
                throw error;
            }
        }

        stop() {
            this.localSessionId += 1;
            clearTimeout(this.localTurnTimer);
            this.localTurnTimer = null;
            this.localConversationActive = false;
            this.localTurnAbortController?.abort();
            this.localTurnAbortController = null;
            this.localPlaybackCancel?.();
            this.stopLocalCapture();
            this.releaseMicrophone();
            this.noteVoiceCut("parada (botón, toque o fin de conversación)");
            this.localTtsAbortController?.abort();
            this.localStream?.getTracks().forEach((track) => track.stop());
            this.dataChannel?.close();
            this.peerConnection?.close();
            this.remoteAudio?.pause();
            this.localAudio?.pause();
            try { this.localBufferSource?.stop(); } catch (_) {}
            if (this.animationFrame) cancelAnimationFrame(this.animationFrame);
            this.audioContext?.close().catch(() => {});
            // The playback context stays open: a new one made later, with no tap, may start suspended and the
            // road warnings said between conversations would be lost in silence.
            this.peerConnection = null;
            this.dataChannel = null;
            this.localStream = null;
            this.remoteAudio = null;
            this.localAudio = null;
            this.localAudioSource = null;
            this.localBufferSource = null;
            this.localTtsAbortController = null;
            this.lmTurnInProgress = false;
            this.audioContext = null;
            this.analyser = null;
            this.localPlaybackAnalyser = null;
            this.animationFrame = null;
            this.connecting = false;
            this.connected = false;
            this.handledToolCalls.clear();
            this.clearVoicebox();
            this.setButtonState("idle");
        }

        async selectNextVoice() {
            const currentIndex = this.voice ? REALTIME_VOICES.indexOf(this.voice) : -1;
            this.voice = REALTIME_VOICES[(currentIndex + 1) % REALTIME_VOICES.length];
            localStorage.setItem(VOICE_STORAGE_KEY, this.voice);

            const wasRunning = this.connected || this.connecting;
            if (wasRunning) {
                this.stop();
                await new Promise((resolve) => setTimeout(resolve, 250));
                await this.start();
            }
            return this.voice;
        }

        async setLocalMode(enabled) {
            if (enabled) await this.unlockLocalAudio();
            if (enabled) {
                const statusResponse = await fetch(`/api/local-tts/status?profile=${encodeURIComponent(this.localProfile)}`, { cache: "no-store" });
                const status = await statusResponse.json().catch(() => ({}));
                if (!statusResponse.ok || !status.ok) {
                    throw new Error("VoxCPM2 o la voz PREX no estan disponibles");
                }
            }

            if (!enabled && !(await this.openAIAvailable())) {
                // No OpenAI key on this PREX: leaving local mode would only break the voicebox.
                return this.localMode;
            }
            if (!enabled && this.brainMode === "lmstudio") {
                this.stop();
                this.brainMode = "openai";
                localStorage.setItem(BRAIN_STORAGE_KEY, "openai");
            }
            this.localMode = enabled;
            localStorage.setItem(LOCAL_MODE_STORAGE_KEY, String(enabled));
            const wasRunning = this.connected || this.connecting;
            if (wasRunning) {
                this.stop();
                await new Promise((resolve) => setTimeout(resolve, 250));
                await this.start();
            }
            return this.localMode;
        }

        /** Whether this server can use OpenAI at all; everything else stays local. */
        async openAIAvailable() {
            try {
                const response = await fetch("/api/lmstudio/status", { cache: "no-store" });
                const status = await response.json();
                return status.openai === true;
            } catch (_) {
                return false;
            }
        }

        async toggleLocalMode() {
            return await this.setLocalMode(!this.localMode);
        }

        async selectNextLocalProfile() {
            const currentIndex = LOCAL_PROFILES.indexOf(this.localProfile);
            const nextProfile = LOCAL_PROFILES[(currentIndex + 1) % LOCAL_PROFILES.length];
            return await this.setLocalProfile(nextProfile);
        }

        async setLocalProfile(profile) {
            const nextProfile = LOCAL_PROFILES.includes(profile) ? profile : "prex";
            const statusResponse = await fetch(`/api/local-tts/status?profile=${encodeURIComponent(nextProfile)}`, { cache: "no-store" });
            const status = await statusResponse.json().catch(() => ({}));
            if (!statusResponse.ok || !status.reference_ready) {
                throw new Error(`La voz ${nextProfile.toUpperCase()} no esta instalada`);
            }
            if (this.localProfile === nextProfile) return this.localProfile;
            const localWasRunning = this.localConversationActive;
            const realtimeWasRunning = this.connected || this.connecting;
            if (localWasRunning || realtimeWasRunning) this.stop();
            this.localProfile = nextProfile;
            localStorage.setItem(LOCAL_PROFILE_STORAGE_KEY, this.localProfile);
            this.calentar();
            this.perfilAPrexPilot();
            // Do not carry one profile's replies into another's context.
            this.lmHistory = [];
            if (localWasRunning) {
                this.localConversationActive = true;
                this.startLMStudioTurn();
            } else if (realtimeWasRunning) {
                await new Promise((resolve) => setTimeout(resolve, 250));
                await this.start();
            }
            return this.localProfile;
        }

        async toggleBrainMode() {
            let next = this.brainMode === "openai" ? "lmstudio" : "openai";
            if (next === "openai" && !(await this.openAIAvailable())) next = "lmstudio";
            if (next === "lmstudio") {
                const response = await fetch("/api/lmstudio/status", { cache: "no-store" });
                const status = await response.json().catch(() => ({}));
                if (!response.ok || !status.ok) throw new Error("LM Studio no esta disponible");
                if (!this.localMode) {
                    this.localMode = true;
                    localStorage.setItem(LOCAL_MODE_STORAGE_KEY, "true");
                }
            } else {
                // Volver a OpenAI restaura tambien su audio remoto. El usuario
                // puede activar despues VoxCPM con ALT + OIL TEMP si lo desea.
                this.localMode = false;
                localStorage.setItem(LOCAL_MODE_STORAGE_KEY, "false");
            }
            if (this.connected || this.connecting || this.localConversationActive) this.stop();
            this.brainMode = next;
            localStorage.setItem(BRAIN_STORAGE_KEY, next);
            return next;
        }

        // The Android app tells us when another app opens a camera (photo or video). Hand over the
        // microphone until it closes: otherwise the camera cannot record while the voicebox listens.
        // Several reasons can ask for the microphone: the camera, or the cast window while the app
        // projects (two voiceboxes listening at once would leave one hearing silence).
        yieldMicrophone(yielded, reason = "camera") {
            this.micYieldReasons = this.micYieldReasons || new Set();
            if (yielded) this.micYieldReasons.add(reason); else this.micYieldReasons.delete(reason);
            this.micYielded = this.micYieldReasons.size > 0;
            if (this.micYielded) { this.localCaptureCancel?.(); this.releaseMicrophone(); }
            // A phone call also silences PREX's voice and music, not just the microphone.
            const music = window.PrexMusic?.audio;
            if (yielded && reason === "call") {
                this.localPlaybackCancel?.();
                this.musicPausedForCall = !!music && !music.paused;
                if (this.musicPausedForCall) music.pause();
            }
            if (!yielded && reason === "call" && this.musicPausedForCall) {
                this.musicPausedForCall = false;
                music?.play().catch(() => {});
            }
        }

        // Con el intermediario de la app (sw-prex.js), lo que PREX no puede contestar llega marcado con X-Prex-Sin-Red:
        // se guarda la pregunta (el texto, o la grabación si ni siquiera se pudo transcribir), PREX lo dice con su voz
        // grabada y, cuando PREX vuelve a contestar, se responde sola, sin pulsar nada.
        sinRedError(pendiente) {
            const error = new Error("SIN CONEXION CON PREX");
            error.sinRed = pendiente;
            return error;
        }

        guardarPendienteSinRed(pendiente) {
            this.pendienteSinRed = pendiente;
            showModeLabel("SIN CONEXIÓN · TE RESPONDO AL VOLVER");
            const perfil = ["prex", "kitt", "karr"].includes(this.localProfile) ? this.localProfile : "prex";
            const aviso = new Audio(`/static/audio/sin-red/${perfil}.wav`);
            aviso.play().catch(() => {});
            if (!this.esperaSinRed) {
                const volver = (e) => { if (e.detail === false) this.responderPendienteSinRed(); };
                window.addEventListener("prex-sin-red", volver);
                // Una pregunta pequeña cada 10 s: si PREX contesta, el intermediario avisa («prex-sin-red» = false).
                const sondeo = setInterval(() => {
                    fetch("/api/lmstudio/status", { cache: "no-store" }).then((r) => {
                        if (r.ok && !r.headers.get("X-Prex-Sin-Red")) this.responderPendienteSinRed();
                    }).catch(() => {});
                }, 10000);
                this.esperaSinRed = () => { window.removeEventListener("prex-sin-red", volver); clearInterval(sondeo); this.esperaSinRed = null; };
            }
        }

        responderPendienteSinRed() {
            const pendiente = this.pendienteSinRed;
            if (!pendiente) return;
            if (this.lmTurnInProgress) { setTimeout(() => this.responderPendienteSinRed(), 2000); return; }
            this.pendienteSinRed = null;
            this.esperaSinRed?.();
            this.localConversationActive = true;
            this.answerAutoListen = true;   // solo esta respuesta; luego en reposo, como estaba
            this.startLMStudioTurn({ ...pendiente, recuperada: true });
        }

        async transcribeBlobLocal(pendiente, signal) {
            const form = new FormData();
            form.append("file", pendiente.blob, "prex.webm");
            form.append("provider", this.sttProvider);
            form.append("language", this.language);
            form.append("capture_ms", String(pendiente.captureMs || 0));
            form.append("speech_onset_ms", String(pendiente.speechOnsetMs || 0));
            form.append("end_by", "");
            const response = await fetch("/api/local-stt", { method: "POST", body: form, signal });
            if (response.headers.get("X-Prex-Sin-Red")) throw this.sinRedError(pendiente);
            const payload = await response.json().catch(() => ({}));
            if (response.status === 422) throw new Error("NO SE HA DETECTADO VOZ");
            if (!response.ok) throw new Error(payload.error || "WHISPER NO PUDO ESCUCHAR");
            this.lastSttUnclear = payload.unclear === true;
            return String(payload.text || "").trim();
        }

        async startLMStudioTurn(pendiente = null) {
            if (this.lmTurnInProgress || !this.localConversationActive) return;
            if (this.micYielded) {
                clearTimeout(this.localTurnTimer);
                this.localTurnTimer = setTimeout(() => this.startLMStudioTurn(), 1000);
                return;
            }
            const sessionId = this.localSessionId;
            const controller = new AbortController();
            this.localTurnAbortController = controller;
            const isCurrent = () => this.localConversationActive && sessionId === this.localSessionId;
            this.lmTurnInProgress = true;
            let stopVisionSound = () => {};
            try {
                await this.unlockLocalAudio();
                if (!isCurrent()) return;
                this.setButtonState("listening");
                if (this.debugMode) showModeLabel("ESCUCHANDO...");
                try { window.PrexAndroid?.paginaEscucha?.(true); } catch (_) {}   // la app suelta el micrófono (Vosk)
                if (pendiente?.recuperada) {
                    showModeLabel("CONEXIÓN RECUPERADA");
                    await this.speakLocally(({ca: "Ja torno a tenir connexió.", en: "I am back online."}[this.language] || "Ya vuelvo a tener conexión."));
                    if (!isCurrent()) return;
                }
                const text = pendiente?.text
                    ?? (pendiente?.blob ? await this.transcribeBlobLocal(pendiente, controller.signal)
                                        : await this.recordAndTranscribeLocal(sessionId, controller.signal));
                if (!isCurrent()) return;
                // A Tesla waits at the app's entry screen: if this is its one-use code, open it there
                // instead of sending the words to the model (Android bridge from the PREX app).
                if (window.PrexAndroid && window.PrexAndroid.voiceEntryPending() && window.PrexAndroid.voiceEntry(text)) {
                    showModeLabel("TESLA DESBLOQUEADO");
                    await this.speakLocally(({ca: "Accés concedit.", en: "Access granted."}[this.language] || "Acceso concedido."));
                    if (this.entryAutoListen) { this.entryAutoListen = false; this.stop(); }
                    return;
                }
                if (this.debugMode) showModeLabel(`HAS DICHO: ${text}`);
                if (this.lastSttUnclear) {
                    // Low-confidence transcription: ask again rather than answer or act on a guess.
                    if (this.debugMode) showModeLabel(`NO SEGURO: ${text}`);
                    await this.speakLocally(({ca: "No t'he entès bé. Ho pots repetir?", en: "I did not quite catch that. Could you repeat it?"}[this.language]
                                                                    || "No te he entendido bien. ¿Puedes repetirlo?"));
                    return;
                }
                this.setButtonState("thinking");
                const normalized = text.normalize("NFD").replace(/[\u0300-\u036f]/g, "").toLowerCase();
                if (/\b(que ves|puedes ver|describe)\b/.test(normalized)) {
                    stopVisionSound = await this.watchVisionCapture(controller.signal);
                }
                const response = await fetch("/api/lmstudio/chat", {
                    method: "POST", headers: { "Content-Type": "application/json" },
                    body: JSON.stringify({ text, history: this.lmHistory, profile: this.localProfile, language: this.language, stream: true, now_playing: window.PrexMusic?.nowPlaying?.() || null }), signal: controller.signal,
                });
                if (response.headers.get("X-Prex-Sin-Red")) throw this.sinRedError({ text });
                if (response.ok && response.headers.get('Content-Type')?.includes('application/x-ndjson')) {
                    stopVisionSound();
                    if (!isCurrent()) return;
                    const answer = await this.speakIncomingSentences(response, controller);
                    if (!isCurrent()) return;
                    this.lmHistory.push({role: 'user', content: text}, {role: 'assistant', content: answer});
                    this.lmHistory = this.lmHistory.slice(-10);
                    return;
                }
                const payload = await response.json().catch(() => ({}));
                stopVisionSound();
                if (!response.ok) throw new Error(payload.error || "LM Studio no pudo responder");
                if (!isCurrent()) return;
                let answer = String(payload.answer || "").trim();
                // Efectos y música se ejecutan en el navegador, donde viven sus
                // controles físicos del Voicebox.
                for (const action of payload.client_actions || []) {
                    if (!isCurrent()) return;
                    const result = await this.executeBrowserAction(action);
                    this.reportVoiceboxAction(action, result);
                    if (!result.ok) throw new Error(result.message || "No se pudo ejecutar el efecto");
                    answer = result.message || "Listo.";
                }
                if (!isCurrent()) return;
                this.lmHistory.push({ role: "user", content: text }, { role: "assistant", content: answer });
                this.lmHistory = this.lmHistory.slice(-10);
                if (payload.narrative) await this.speakNarrative(answer);
                else await this.speakLocally(answer);
            } catch (error) {
                stopVisionSound();
                if (isCurrent() && error.sinRed) {
                    this.setButtonState("idle");
                    this.localConversationActive = false;
                    this.releaseMicrophone();
                    this.guardarPendienteSinRed(error.sinRed);
                    return;
                }
                if (isCurrent() && error.name !== "AbortError") {
                    const noSpeech = error?.message === "NO SE HA DETECTADO VOZ";
                    this.setButtonState(noSpeech ? "listening" : "idle");
                    if (!noSpeech) {
                        this.setKinectLedForState("error");
                        this.localConversationActive = false;
                        this.releaseMicrophone();
                        showModeLabel(error.message || "ERROR DE VOZ LOCAL", true);
                    }
                    console.error("PREX local:", error);
                }
            } finally {
                stopVisionSound();
                window.PrexMusic?.duck(false);
                try { window.PrexAndroid?.paginaEscucha?.(false); } catch (_) {}
                if (sessionId === this.localSessionId) {
                    this.stopLocalCapture();
                    this.lmTurnInProgress = false;
                    this.localTurnAbortController = null;
                    if (this.answerAutoListen) {
                        // One turn only, for the answer to PREX's own question: back to idle afterwards.
                        this.answerAutoListen = false;
                        if (this.localConversationActive) this.stop();
                    } else if (this.localConversationActive) {
                        this.localTurnTimer = setTimeout(() => this.startLMStudioTurn(), 600);   // let the car speakers fall silent (they echoed into the mic)
                    }
                }
            }
        }

        async watchVisionCapture(signal) {
            const audio = new Audio("/audio/sonido_ordenador.mp3");
            audio.volume = 0.18;
            audio.loop = true;
            let stopped = false;
            let timer = null;
            const stop = () => {
                stopped = true;
                clearTimeout(timer);
                audio.pause();
                audio.currentTime = 0;
                signal.removeEventListener("abort", stop);
            };
            signal.addEventListener("abort", stop, { once: true });
            if (signal.aborted) { stop(); return stop; }
            const snapshot = async () => {
                const response = await fetch("/api/vision/status", { signal, cache: "no-store" });
                if (!response.ok) throw new Error("Estado de captura no disponible");
                return (await response.json()).last_snapshot;
            };
            try {
                const previous = (await snapshot())?.at || 0;
                const poll = async () => {
                    if (stopped) return;
                    try {
                        const current = await snapshot();
                        if (stopped) return;
                        if (current?.ok && current.at > previous) {
                            await audio.play();
                            if (stopped) audio.pause();
                            return;
                        }
                        timer = setTimeout(poll, 700);
                    } catch (error) {
                        stop();
                        if (error.name !== "AbortError") console.info("PREX: efecto de procesamiento no disponible", error.message);
                    }
                };
                if (!stopped) timer = setTimeout(poll, 700);
            } catch (error) {
                stop();
            }
            return stop;
        }

        releaseMicrophone() {
            // Revoke a pending browser permission request as well as an open stream.
            this.micRequestGeneration = (this.micRequestGeneration || 0) + 1;
            this.micStream?.getTracks().forEach((track) => track.stop());
            this.micStream = null;
        }

        stopLocalCapture() {
            this.localCaptureCancel?.();
            this.localCaptureCancel = null;
            if (this.localCaptureFrame) cancelAnimationFrame(this.localCaptureFrame);
            this.localCaptureFrame = null;
            if (this.localRecorder?.state === "recording") this.localRecorder.stop();
            if (this.localCaptureStream && this.localCaptureStream !== this.micStream) {
                this.localCaptureStream.getTracks().forEach((track) => track.stop());
            }
            this.localCaptureContext?.close().catch(() => {});
            this.localRecorder = null;
            this.localCaptureStream = null;
            this.localCaptureContext = null;
        }

        async recordAndTranscribeLocal(sessionId = this.localSessionId, signal) {
            if (!navigator.mediaDevices?.getUserMedia || !window.MediaRecorder) {
                throw new Error("ESTE NAVEGADOR NO PERMITE GRABAR");
            }
            // Turn-based: the microphone is closed while PREX speaks, so no echo cancellation is needed.
            // Asking for it makes Android switch to call mode: on a car's Bluetooth that opens the
            // hands-free channel each turn (music ducks, volume jumps, "call" hangs up). Plain capture
            // keeps the phone's own microphone and leaves the car audio as media.
            // The microphone stays open between turns: reopening it each turn took ~0.5 s and, with the
            // 0.5 s pause before the next turn, the first word of a quick reply was lost.
            const micGeneration = this.micRequestGeneration || 0;
            const captureIsCurrent = () => this.localConversationActive && sessionId === this.localSessionId
                && !signal?.aborted && !this.micYielded && micGeneration === (this.micRequestGeneration || 0);
            if (!captureIsCurrent()) throw new DOMException("Conversación cancelada", "AbortError");
            let stream = this.micStream;
            let acquired = false;
            // A track Android silenced (call, another app, page in background) stays "live" but muted and
            // delivers silence forever: reopen it instead of reusing it.
            if (!stream || !stream.getAudioTracks().some(track => track.readyState === "live" && !track.muted && track.enabled)) {
                stream?.getTracks().forEach(track => track.stop());
                stream = await navigator.mediaDevices.getUserMedia({ audio: {
                    echoCancellation: false, noiseSuppression: false, autoGainControl: false, channelCount: 1,
                }});
                acquired = true;
            }
            if (!captureIsCurrent()) {
                // This continuation owns only its returned stream, never a newer session's microphone.
                if (acquired) stream.getTracks().forEach(track => track.stop());
                throw new DOMException("Conversación cancelada", "AbortError");
            }
            this.micStream = stream;
            this.localCaptureStream = stream;
            const mimeType = MediaRecorder.isTypeSupported("audio/webm;codecs=opus") ? "audio/webm;codecs=opus" : "";
            const recorder = new MediaRecorder(stream, mimeType ? { mimeType } : undefined);
            this.localRecorder = recorder;
            const chunks = [];
            // Each 250 ms chunk also goes to the server while the driver speaks: Silero there says when the
            // sentence ended (this page's loudness detector never heard the end over road noise: 19 of 45
            // sentences ran to 12 s), and the recording is already there when it is time to transcribe.
            const live = {
                id: (crypto.randomUUID?.() || `${Date.now()}-${Math.random()}`).slice(0, 40),
                seq: 0, onset: -1, answeredAt: 0, ended: false, reason: "", failed: false, uploads: [], endBy: "",
            };
            recorder.ondataavailable = (event) => {
                if (!event.data.size) return;
                chunks.push(event.data);
                const seq = live.seq++;
                live.uploads.push(fetch("/api/stt-stream", {
                    method: "POST", body: event.data, signal,
                    headers: { "X-Stream": live.id, "X-Seq": String(seq), "X-Onset": String(live.onset) },
                }).then(r => r.ok ? r.json() : Promise.reject(new Error(String(r.status)))).then((answer) => {
                    live.answeredAt = performance.now();
                    live.ended = answer.ended === true;
                    live.reason = answer.reason || "";
                }).catch(() => { live.failed = true; }));
            };
            const finished = new Promise((resolve, reject) => {
                recorder.onerror = () => reject(new Error("ERROR AL GRABAR EL MICROFONO"));
                recorder.onstop = () => resolve(new Blob(chunks, { type: recorder.mimeType || "audio/webm" }));
            });
            const recorderStarted = new Promise((resolve) => {
                recorder.onstart = () => {
                    if (this.localConversationActive && sessionId === this.localSessionId) {
                        showModeLabel("ESCUCHANDO...");
                    }
                    resolve();
                };
            });
            recorder.start(250);
            // El reloj comienza cuando MediaRecorder confirma que ya conserva
            // audio, no cuando se solicita activar el codificador.
            await recorderStarted;
            if (!captureIsCurrent() || this.localRecorder !== recorder) {
                if (recorder.state === "recording") recorder.stop();
                throw new DOMException("Conversación cancelada", "AbortError");
            }

            const AudioCtx = window.AudioContext || window.webkitAudioContext;
            const context = new AudioCtx();
            this.localCaptureContext = context;
            const analyser = context.createAnalyser();
            analyser.fftSize = 512;
            // The detector only listens to the voice band (200-3400 Hz; a male voice keeps its fundamental above ~100 Hz but most of its energy above 200): bass and cymbals of a song no
            // longer count as speech. The recording sent to Whisper is the full, unfiltered signal.
            const voiceLow = context.createBiquadFilter();
            voiceLow.type = "highpass"; voiceLow.frequency.value = 200;
            const voiceHigh = context.createBiquadFilter();
            voiceHigh.type = "lowpass"; voiceHigh.frequency.value = 3400;
            context.createMediaStreamSource(stream).connect(voiceLow);
            voiceLow.connect(voiceHigh);
            voiceHigh.connect(analyser);
            const samples = new Uint8Array(analyser.fftSize);
            const startedAt = performance.now();
            let speechStarted = false;
            let lastSpeechAt = startedAt;
            let accumulatedVoiceMs = 0;
            let previousMonitorAt = startedAt;
            let speechStartedAt = 0;
            let ambient = 0.006;
            let musicLeak = 1.0;   // conservative start; learnt within the first second of music
            let peakRms = 0, peakMicRms = 0, lastThreshold = 0;
            await new Promise((resolve) => {
                this.localCaptureCancel = () => {
                    if (recorder.state === "recording") recorder.stop();
                    resolve();
                };
                const monitor = () => {
                    analyser.getByteTimeDomainData(samples);
                    let sum = 0;
                    for (const value of samples) { const n = (value - 128) / 128; sum += n * n; }
                    const micRms = Math.sqrt(sum / samples.length);
                    // La música del propio voicebox también entra por el micrófono. Mientras no se habla
                    // aprendemos qué fracción llega (musicLeak) y la restamos: solo cuenta como voz lo que
                    // sobresale por encima de la música esperada.
                    const music = window.PrexMusic?.outputLevel?.() || 0;
                    if (!speechStarted && music > 0.005) {
                        // Track the floor of mic/music: fall fast, rise very slowly. A fast symmetric
                        // average would learn the driver's voice as "music" and subtract it, so nothing
                        // would be heard while a song plays.
                        const ratio = Math.min(4, micRms / music);
                        musicLeak = ratio < musicLeak ? musicLeak * 0.8 + ratio * 0.2 : musicLeak * 0.995 + ratio * 0.005;
                    }
                    const rms = Math.max(0, micRms - musicLeak * music * 1.25);
                    // El Voicebox no debe "hablar" por ventilación, carretera o
                    // el ruido de reposo del micrófono. Restamos su suelo medido
                    // antes de aplicar la sensibilidad elegida.
                    const micNoiseFloor = Math.max(0.008, ambient * 1.35);
                    const visualLevel = this.normalizeVoiceboxLevel(
                        Math.max(0, rms - micNoiseFloor) * 1000,
                        "microphone"
                    );
                    // While the voicebox's own music plays and nobody speaks, the music drives the LEDs:
                    // drawing the (near silent) microphone level too overwrote it every frame, so after a
                    // profile change (which restarts listening) the voicebox stopped following the song.
                    if (this.microphoneMayDrawVoicebox(speechStarted, music)) {
                        this.updateColumn("centralColumn", visualLevel);
                        this.updateColumn("firstColumn", this.kittSideLevel(visualLevel));
                        this.updateColumn("thirdColumn", this.kittSideLevel(visualLevel));
                    }
                    const now = performance.now();
                    const frameMs = Math.min(50, now - previousMonitorAt);
                    previousMonitorAt = now;
                    if (!speechStarted && now - startedAt < 700) {
                        // Si el usuario habla inmediatamente, su voz no debe
                        // convertirse en el nivel de ruido de referencia.
                        const noiseSample = Math.min(rms, ambient * 1.5);
                        ambient = Math.min(0.018, ambient * 0.92 + noiseSample * 0.08);
                    }
                    // Floor 0.009: with the voice-band filter a normal voice over music peaks at 0.014-0.021, and room noise stays at
                    // 0.0007-0.0009. The threshold is the floor ×1.7: on a phone's own mic the floor is ~0.005 (ten times the car's) and a normal
                    // voice peaks at 0.015-0.058 without holding 140 ms over 0.013.
                    const threshold = Math.max(0.008, ambient * 1.7);
                    peakRms = Math.max(peakRms, rms); peakMicRms = Math.max(peakMicRms, micRms); lastThreshold = threshold;
                    if (!speechStarted) {
                        if (rms > threshold) {
                            accumulatedVoiceMs += frameMs;
                            if (accumulatedVoiceMs >= 100) {   // 100 ms (was 140): a low voice only peaks between syllables
                                speechStarted = true;
                                window.PrexMusic?.duck(true);
                                speechStartedAt = now - accumulatedVoiceMs;
                                lastSpeechAt = now;
                                live.onset = Math.max(0, Math.round(speechStartedAt - startedAt));
                            }
                        } else {
                            // La cancelacion de ruido produce huecos entre silabas.
                            // Decaer suavemente evita perder toda la deteccion.
                            accumulatedVoiceMs = Math.max(0, accumulatedVoiceMs - frameMs * 0.2);
                        }
                    } else if (rms > Math.max(threshold * 0.8, ambient * 1.4)) {
                        // Above the mic's own noise: with the lower start threshold, ×0.65 sat inside the noise
                        // (0.005-0.0065) and a sentence never ended until the 12 s limit.
                        lastSpeechAt = now;
                    }
                    // Silero decides while the server answers (each chunk, every 250 ms); without it (tunnel cut,
                    // old server) the loudness detector below is the fallback.
                    const serverListening = !live.failed && live.answeredAt && now - live.answeredAt < 1000;
                    const endedBySilence = speechStarted && now - speechStartedAt > 300
                        && (serverListening ? live.ended : now - lastSpeechAt > 1100);
                    // The 12 s ran from the start of listening, so someone who began after 2 s and spoke for 10 was
                    // cut (102 sentences in the log). 12 s to start speaking; once speaking, up to 30 s, and the
                    // sentence still ends at the first real pause.
                    const timedOut = speechStarted ? now - speechStartedAt > 30000 : now - startedAt > 12000;
                    if (timedOut && !speechStarted && peakMicRms > lastThreshold * 0.4) {
                        // «It doesn't hear me»: report the detector's levels so the threshold can be tuned.
                        try {
                            navigator.sendBeacon("/api/voicebox-miss", new Blob([JSON.stringify({
                                ambient, peak: peakRms, peak_mic: peakMicRms, threshold: lastThreshold,
                                music_leak: musicLeak, music: window.PrexMusic?.outputLevel?.() || 0,
                            })], { type: "application/json" }));
                        } catch (_) { /* diagnosis only */ }
                    }
                    // A road warning waits for a gap: if nobody has started speaking, stop listening and say it.
                    if (!speechStarted && this.pendingAnnouncement) {
                        live.endBy = "aviso";
                        this.localCaptureCancel?.();
                        return;
                    }
                    if (endedBySilence || timedOut) {
                        live.endBy = timedOut && !endedBySilence ? "limite" : serverListening ? "silero" : "volumen";
                        this.localCaptureCancel?.();
                        return;
                    }
                    this.localCaptureFrame = requestAnimationFrame(monitor);
                };
                monitor();
            });
            const blob = await finished;
            if (sessionId !== this.localSessionId) throw new DOMException("Conversación cancelada", "AbortError");
            this.stopLocalCapture();
            if (!this.localConversationActive) throw new Error("CONVERSACION CANCELADA");
            const captureMs = Math.round(performance.now() - startedAt);
            const speechOnsetMs = speechStarted ? Math.max(0, Math.round(speechStartedAt - startedAt)) : -1;
            if (!speechStarted && this.pendingAnnouncement) {
                const warning = this.pendingAnnouncement;
                this.pendingAnnouncement = null;
                await this.speakLocally(warning).then(() => this.noteAnnouncement(warning))
                    .catch((error) => console.warn("PREX: aviso de ruta no dicho:", error));
            }
            if (!speechStarted || performance.now() - speechStartedAt < 300 || blob.size < 1000
                || (live.ended && live.reason === "sin voz")) {
                throw new Error("NO SE HA DETECTADO VOZ");
            }
            this.setKinectLedForState("transcribing");
            showModeLabel("TRANSCRIBIENDO...");
            this.clearVoicebox();
            const sttForm = (streamed) => {
                const form = new FormData();
                if (streamed) {
                    form.append("stream_id", live.id);
                    form.append("chunks", String(live.seq));
                } else {
                    form.append("file", blob, "prex.webm");
                }
                form.append("provider", this.sttProvider);
                form.append("language", this.language);
                form.append("capture_ms", String(captureMs));
                form.append("speech_onset_ms", String(speechOnsetMs));
                form.append("end_by", live.endBy || "");
                return form;
            };
            // The last chunk is sent when the recorder stops; once every chunk is on the server, only the
            // stream's id travels. Anything missing (a chunk lost on the way): upload the whole recording.
            await Promise.race([Promise.all(live.uploads), new Promise(resolve => setTimeout(resolve, 3000))]);
            const streamed = !live.failed && live.answeredAt > 0;
            let response = await fetch("/api/local-stt", { method: "POST", body: sttForm(streamed), signal });
            if (response.headers.get("X-Prex-Sin-Red")) throw this.sinRedError({ blob, captureMs, speechOnsetMs });
            if (streamed && response.status === 409) {
                response = await fetch("/api/local-stt", { method: "POST", body: sttForm(false), signal });
            }
            const payload = await response.json().catch(() => ({}));
            if (response.status === 422) throw new Error("NO SE HA DETECTADO VOZ");
            if (!response.ok) throw new Error(payload.error || "WHISPER NO PUDO ESCUCHAR");
            this.lastSttUnclear = payload.unclear === true;
            return String(payload.text || "").trim();
        }

        selectNextSttProvider() {
            const currentIndex = STT_PROVIDERS.indexOf(this.sttProvider);
            this.sttProvider = STT_PROVIDERS[(currentIndex + 1) % STT_PROVIDERS.length];
            localStorage.setItem(STT_STORAGE_KEY, this.sttProvider);
            return this.sttProvider;
        }

        setLanguage(language) {
            const next = CONVERSATION_LANGUAGES.includes(language) ? language : "es";
            this.language = next;
            savePreference(LANGUAGE_STORAGE_KEY, next);
            savePreference(LANGUAGE_DEFAULT_SEEN_KEY, DEFAULT_LANGUAGE);
            this.lmHistory = [];
            return next;
        }

        async selectNextLanguage() {
            const currentIndex = CONVERSATION_LANGUAGES.indexOf(this.language);
            const next = this.setLanguage(CONVERSATION_LANGUAGES[(currentIndex + 1) % CONVERSATION_LANGUAGES.length]);
            // OpenAI Realtime fija las instrucciones al crear la sesión. Si
            // está conectada, la recreamos desde este mismo gesto de botón para
            // que el aviso visual y el idioma hablado nunca se separen.
            if (this.connected || this.connecting || this.localConversationActive) {
                this.stop();
                await new Promise(resolve => setTimeout(resolve, 120));
                await this.toggle();
            }
            return next;
        }

        async unlockLocalAudio() {
            if (!this.localAudio) {
                this.localAudio = new Audio();
                this.localAudio.playsInline = true;
            }
            // WAV PCM mono de silencio. Reproducirlo durante el gesto del usuario
            // autoriza este mismo elemento para la respuesta que llegara despues.
            const silentWav = "data:audio/wav;base64,UklGRiQAAABXQVZFZm10IBAAAAABAAEAQB8AAEAfAAABAAgAZGF0YQAAAAA=";
            const audio = this.localAudio;
            const AudioContextClass = window.AudioContext || window.webkitAudioContext;
            if (AudioContextClass) {
                if (!this.localPlaybackContext || this.localPlaybackContext.state === "closed") {
                    this.localPlaybackContext = new AudioContextClass();
                }
                await this.localPlaybackContext.resume().catch(() => {});
            }
            const previousSource = audio.src;
            try {
                audio.src = silentWav;
                await audio.play();
                audio.pause();
            } catch (error) {
                console.warn("PREX: Chrome no permitio desbloquear el audio", error);
            } finally {
                audio.removeAttribute("src");
                if (previousSource && !previousSource.startsWith("blob:")) audio.src = previousSource;
            }
        }

        /** Sentences for pipelined speech; very short ones ride along with the next. */
        speechChunks(text) {
            const sentences = (text.match(/[^.!?¿¡]+[.!?…]*/g) || [text]).map((item) => item.trim()).filter(Boolean);
            const chunks = [];
            for (const sentence of sentences) {
                if (chunks.length && chunks[chunks.length - 1].length < 25) chunks[chunks.length - 1] += ` ${sentence}`;
                else chunks.push(sentence);
            }
            return chunks.length ? chunks : [text];
        }

        // What PREX says by itself (radars, the road's limit, Guardian, parking) goes into the recent history, so a
        // reply to it («¿dónde?», «ya lo sé, KARR») is understood. As a pair: the local model wants user and
        // assistant turns alternating.
        noteAnnouncement(text, context) {
            const said = String(text || "").trim();
            if (!said) return;
            // Worded as its own perception: a label such as «[Aviso automático…]» makes a small model answer
            // the label («mira tú mismo») instead of saying the warning.
            const note = context
                ? `(Sin que el conductor hable, avisas por ${context}. Si te pregunta, dale estos datos.)`
                : "(Sin que el conductor hable, das este aviso. Si te pregunta, explícaselo.)";
            this.lmHistory.push({ role: "user", content: note }, { role: "assistant", content: said });
            this.lmHistory = this.lmHistory.slice(-10);
        }

        /** True when this PREX has no cloned voice at all (no NVIDIA card): answers are written instead. */
        async sinVozClonada() {
            if (this.vozClonada === true) return false;
            try {
                const response = await fetch(`/api/local-tts/status?profile=${encodeURIComponent(this.localProfile)}`, { cache: "no-store" });
                if (!response.ok) return false;
                const status = await response.json();
                if (status.ok === true) this.vozClonada = true;
                return status.installed === false;
            } catch (_) {
                return false;
            }
        }

        /** Shows the answer in writing, and says it if the browser has a voice of its own that works offline. */
        async escribirRespuesta(chunks, controller) {
            let box = document.getElementById("prex-escrito");
            if (!box) {
                box = document.createElement("div");
                box.id = "prex-escrito";
                box.setAttribute("role", "status");
                document.body.appendChild(box);
            }
            clearTimeout(this.escritoTimer);
            box.textContent = "";
            box.hidden = true;
            const synth = window.speechSynthesis;
            const cancel = () => { controller.abort(); synth?.cancel(); };
            this.localPlaybackCancel = cancel;
            let text = "";
            try {
                for await (const chunk of chunks) {
                    if (controller.signal.aborted) break;
                    text = `${text} ${chunk}`.trim();
                    box.textContent = text;
                    box.hidden = false;
                    this.setButtonState("speaking");
                    // localService only: the others send what is said to an outside company.
                    const voice = synth?.getVoices?.().find((v) => v.localService && v.lang.toLowerCase().startsWith(this.language));
                    if (!voice) continue;
                    await new Promise((resolve) => {
                        const phrase = new SpeechSynthesisUtterance(chunk);
                        phrase.voice = voice;
                        phrase.lang = voice.lang;
                        const limit = setTimeout(resolve, 5000 + chunk.length * 150);
                        phrase.onend = phrase.onerror = () => { clearTimeout(limit); resolve(); };
                        controller.signal.addEventListener("abort", () => { clearTimeout(limit); synth.cancel(); resolve(); }, { once: true });
                        synth.speak(phrase);
                    });
                }
            } finally {
                if (this.localPlaybackCancel === cancel) this.localPlaybackCancel = null;
                this.escritoTimer = setTimeout(() => { box.hidden = true; }, 15000 + text.length * 80);
            }
            if (controller.signal.aborted) throw new DOMException("Conversación cancelada", "AbortError");
            if (this.localTtsAbortController === controller) this.setButtonState("listening");
        }

        async speakLocally(text) {
            const cleanText = String(text || "").trim();
            if (!cleanText) {
                this.setButtonState("listening");
                return;
            }
            this.noteVoiceCut(`otra voz empieza: ${cleanText.slice(0, 40)}`);
            this.setButtonState("thinking");
            this.setKinectLedForState("synthesizing");
            this.localTtsAbortController?.abort();
            this.localTtsAbortController = new AbortController();
            const ttsController = this.localTtsAbortController;
            const chunks = this.speechChunks(cleanText);
            if (await this.sinVozClonada()) {
                await this.escribirRespuesta(chunks, ttsController);
                return;
            }
            // Streaming: the voice starts ~0.5 s after the answer instead of after a whole
            // sentence (~4-5 s). If the server cannot stream, use the sentence-by-sentence path.
            if (this.localStreamingAvailable !== false) {
                try {
                    await this.speakLocallyStreaming(chunks, ttsController);
                    return;
                } catch (error) {
                    if (error?.name === "AbortError" || error?.streamStarted) throw error;
                    this.localStreamingAvailable = false;
                    console.warn("PREX: voz sin streaming:", error);
                }
            }
            // VoxCPM2 takes seconds per answer: synthesise sentence N+1 while N plays, so the
            // driver hears the first words after one sentence instead of the whole reply.
            let pending = this.fetchLocalSpeech(chunks[0], ttsController);
            for (let index = 0; index < chunks.length; index++) {
                const audioBytes = await pending;
                pending = index + 1 < chunks.length ? this.fetchLocalSpeech(chunks[index + 1], ttsController) : null;
                pending?.catch(() => {});
                await this.playLocalSpeech(audioBytes, ttsController, index === chunks.length - 1, index === 0);
            }
        }

        async speakIncomingSentences(response, turnController) {
            this.noteVoiceCut("empieza otra respuesta");
            this.localTtsAbortController?.abort();
            const ttsController = new AbortController();
            this.localTtsAbortController = ttsController;
            const abort = () => ttsController.abort();
            turnController.signal.addEventListener('abort', abort, {once: true});
            const reader = response.body.getReader();
            const decoder = new TextDecoder();
            let answer = '';
            let completed = false;
            const chunks = async function* () {
                let pending = '';
                try {
                    for (;;) {
                        const {value, done} = await reader.read();
                        pending += decoder.decode(value || new Uint8Array(), {stream: !done});
                        let end;
                        while ((end = pending.indexOf('\n')) >= 0) {
                            const line = pending.slice(0, end); pending = pending.slice(end + 1);
                            if (!line.trim()) continue;
                            const event = JSON.parse(line);
                            if (event.type === 'sentence') yield event.text;
                            else if (event.type === 'done') {answer = event.answer || ''; completed = true;}
                            else if (event.type === 'error') throw new Error(event.error);
                        }
                        if (done) break;
                    }
                    if (!completed || pending.trim()) throw new Error('Respuesta local incompleta');
                } finally {
                    await reader.cancel().catch(() => {});
                    reader.releaseLock();
                }
            };
            try {
                if (await this.sinVozClonada()) await this.escribirRespuesta(chunks(), ttsController);
                else await this.speakLocallyStreaming(chunks(), ttsController);
                return answer;
            } catch (error) {
                ttsController.abort();
                throw error;
            } finally {
                turnController.signal.removeEventListener('abort', abort);
            }
        }

        async prepareLocalPlayback() {
            const AudioContextClass = window.AudioContext || window.webkitAudioContext;
            if (!AudioContextClass) throw new Error("El navegador no permite reproducir la voz");
            if (!this.localPlaybackContext || this.localPlaybackContext.state === "closed") {
                this.localPlaybackContext = new AudioContextClass();
            }
            await this.localPlaybackContext.resume();
            if (this.localPlaybackContext.state !== "running") {
                throw new Error("audio bloqueado; toca el altavoz otra vez");
            }
            if (!this.localPlaybackAnalyser) {
                this.localPlaybackAnalyser = this.localPlaybackContext.createAnalyser();
                this.localPlaybackAnalyser.fftSize = 32;
                this.localPlaybackAnalyser.smoothingTimeConstant = 0.35;
                this.connectVoiceOutput();
            }
            this.analyser = this.localPlaybackAnalyser;
            return this.localPlaybackContext;
        }

        // Plays the reply while VoxCPM2 generates it: every PCM piece is laid on one continuous
        // timeline, so pieces and sentences join without gaps. Playback starts once a short
        // cushion is buffered (generation runs at ~0.9x real time) plus the PREX/KARR ignition.
        async speakLocallyStreaming(chunks, ttsController) {
            const ctx = await this.prepareLocalPlayback();
            const theme = document.documentElement.dataset.theme;
            const ignition = ["prex", "karr"].includes(theme) ? 0.26 : 0;
            const PREROLL = 0.35;
            const timeline = { next: 0, started: false, waiting: [], buffered: 0, last: null, sources: new Set() };
            let animation = null;
            const stopAll = () => {
                for (const source of timeline.sources) { try { source.stop(); } catch (_) {} }
                timeline.sources.clear();
            };
            ttsController.signal.addEventListener("abort", stopAll, { once: true });
            const cancelPlayback = () => { stopAll(); ttsController.abort(); };
            this.localPlaybackCancel = cancelPlayback;
            const play = (buffer) => {
                const source = ctx.createBufferSource();
                source.buffer = buffer;
                source.connect(this.localPlaybackAnalyser);
                const at = Math.max(timeline.next, ctx.currentTime + 0.02);
                source.start(at);
                timeline.next = at + buffer.duration;
                timeline.sources.add(source);
                source.onended = () => timeline.sources.delete(source);
                timeline.last = source;
            };
            const begin = () => {
                timeline.started = true;
                timeline.next = ctx.currentTime + ignition;
                this.setButtonState("speaking");
                animation = this.animateVoicebox();
                for (const buffer of timeline.waiting.splice(0)) play(buffer);
            };
            const schedule = (buffer) => {
                if (timeline.started) return play(buffer);
                timeline.waiting.push(buffer);
                timeline.buffered += buffer.duration;
                if (timeline.buffered >= PREROLL) begin();
            };
            let cut = null;
            try {
                for await (const chunk of chunks) {
                    try {
                        await this.streamLocalSpeech(chunk, ctx, schedule, ttsController, timeline);
                    } catch (error) {
                        // Once some voice has been queued, never replay the answer from the start.
                        if (!timeline.started && !timeline.waiting.length) throw error;
                        error.streamStarted = true;
                        if (error?.name === "AbortError" || ttsController.signal.aborted) throw error;
                        cut = error;   // the voice broke off: what has arrived is heard first, then the error is shown
                        break;
                    }
                }
                if (!timeline.started && timeline.waiting.length) begin();
                if (timeline.last) {
                    await new Promise((resolve) => {
                        if (ctx.currentTime >= timeline.next) return resolve();
                        timeline.last.addEventListener("ended", resolve, { once: true });
                        ttsController.signal.addEventListener("abort", resolve, { once: true });
                    });
                }
            } finally {
                if (this.localPlaybackCancel === cancelPlayback && timeline.sources.size === 0) this.localPlaybackCancel = null;
                if (animation) this.clearVoicebox(animation);
            }
            if (ttsController.signal.aborted) throw new DOMException("Conversación cancelada", "AbortError");
            if (cut) throw cut;
            if (this.localTtsAbortController === ttsController) this.setButtonState("listening");
        }

        // Opus is ~25x lighter than raw PCM over 4G; only asked for when this browser can decode it.
        opusSupported() {
            if (!this.opusSupport) {
                this.opusSupport = "AudioDecoder" in window
                    ? AudioDecoder.isConfigSupported({ codec: "opus", sampleRate: 48000, numberOfChannels: 1 })
                        .then((r) => !!r.supported).catch(() => false)
                    : Promise.resolve(false);
            }
            return this.opusSupport;
        }

        async streamLocalSpeech(cleanText, ctx, schedule, ttsController, timeline) {
            const codec = await this.opusSupported() ? "opus" : "pcm";
            const response = await fetch("/api/local-tts/stream", {
                method: "POST",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({ text: cleanText, profile: this.localProfile, language: this.language, codec, voice: this.voice, voz_incluida: localStorage.getItem("prex_voz_incluida") || "" }),
                signal: ttsController.signal,
            });
            if (!response.ok || !response.body?.getReader) {
                const payload = await response.json().catch(() => ({}));
                const error = new Error(payload.error || `voz en streaming no disponible (HTTP ${response.status})`);
                error.streamStarted = timeline.started || timeline.waiting.length > 0;
                throw error;
            }
            mostrarVoz(response);
            const rate = Number(response.headers.get("X-Sample-Rate")) || 48000;
            const reader = response.body.getReader();
            if (response.headers.get("X-Codec") === "opus") {
                const before = timeline.waiting.length + timeline.sources.size;
                try {
                    await this.decodeOpusStream(reader, rate, ctx, schedule);
                    this.reportVoiceCodec(true, "opus");
                    return;
                } catch (error) {
                    if (error?.name === "AbortError" || timeline.started || timeline.waiting.length + timeline.sources.size > before) throw error;
                    // Nothing played: this browser claims Opus but cannot decode it. Use PCM from now on and repeat the chunk.
                    this.opusSupport = Promise.resolve(false);
                    this.reportVoiceCodec(false, String(error?.message || error));
                    return this.streamLocalSpeech(cleanText, ctx, schedule, ttsController, timeline);
                }
            }
            let carry = null;   // an odd byte left over from the previous network piece
            for (;;) {
                const { value, done } = await reader.read();
                if (done) break;
                let bytes = value;
                if (carry) { bytes = new Uint8Array(carry.length + value.length); bytes.set(carry); bytes.set(value, carry.length); carry = null; }
                if (bytes.length % 2) { carry = bytes.slice(-1); bytes = bytes.subarray(0, bytes.length - 1); }
                if (!bytes.length) continue;
                const samples = new Int16Array(bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.length));
                const buffer = ctx.createBuffer(1, samples.length, rate);
                const channel = buffer.getChannelData(0);
                for (let i = 0; i < samples.length; i++) channel[i] = samples[i] / 32768;
                schedule(buffer);
            }
        }

        // Once per session (and on every Opus failure) the server log says which voice codec this browser really used.
        reportVoiceCodec(ok, detail) {
            if (ok && this.voiceCodecReported) return;
            this.voiceCodecReported = true;
            const chrome = (navigator.userAgent.match(/Chrom(e|ium)\/(\d+)/) || [])[2] || "?";
            fetch("/api/voicebox/action-result", {
                method: "POST",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({ action: { client_action: "voz", button: ok ? "opus" : "opus-fallo" },
                                       result: { ok, message: `${detail} | Chromium ${chrome} | ${navigator.userAgent.includes("Tesla") ? "Tesla" : "otro"}` } }),
            }).catch(() => {});
        }

        // The server sends each 20 ms Opus packet as a 2-byte big-endian length plus the packet.
        async decodeOpusStream(reader, rate, ctx, schedule) {
            let failure = null, decoded = 0, packets = 0;
            const decoder = new AudioDecoder({
                output: (data) => {
                    // An exception here would be swallowed by the decoder and the voice would be silently lost.
                    try {
                        const buffer = ctx.createBuffer(1, data.numberOfFrames, data.sampleRate);
                        data.copyTo(buffer.getChannelData(0), { planeIndex: 0, format: "f32-planar" });
                        decoded++;
                        schedule(buffer);
                    } catch (error) {
                        failure = failure || error;
                    } finally {
                        data.close();
                    }
                },
                error: (error) => { failure = error; },
            });
            decoder.configure({ codec: "opus", sampleRate: rate, numberOfChannels: 1 });
            let pending = new Uint8Array(0);
            let timestamp = 0;
            try {
                for (;;) {
                    const { value, done } = await reader.read();
                    if (done) break;
                    const joined = new Uint8Array(pending.length + value.length);
                    joined.set(pending);
                    joined.set(value, pending.length);
                    let at = 0;
                    while (joined.length - at >= 2) {
                        const size = (joined[at] << 8) | joined[at + 1];
                        if (joined.length - at - 2 < size) break;
                        decoder.decode(new EncodedAudioChunk({ type: "key", timestamp, data: joined.subarray(at + 2, at + 2 + size) }));
                        timestamp += 20000;
                        packets++;
                        at += 2 + size;
                    }
                    pending = joined.slice(at);
                    if (failure) throw failure;
                }
                await decoder.flush();
                if (failure) throw failure;
                if (packets && !decoded) throw new Error(`Opus: ${packets} paquetes sin audio decodificado`);
            } finally {
                if (decoder.state !== "closed") decoder.close();
            }
        }

        async fetchLocalSpeech(cleanText, ttsController) {
            const response = await fetch("/api/local-tts", {
                method: "POST",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({ text: cleanText, profile: this.localProfile, language: this.language, voice: this.voice, voz_incluida: localStorage.getItem("prex_voz_incluida") || "" }),
                signal: ttsController.signal,
            });
            if (!response.ok) {
                const payload = await response.json().catch(() => ({}));
                throw new Error(payload.error || "No se pudo generar la voz local");
            }
            mostrarVoz(response);

            return await response.arrayBuffer();
        }

        async playLocalSpeech(audioBytes, ttsController, last, first = false) {
            if (ttsController.signal.aborted) throw new DOMException("Conversación cancelada", "AbortError");
            const AudioContextClass = window.AudioContext || window.webkitAudioContext;
            if (!AudioContextClass) throw new Error("El navegador no permite reproducir la voz");
            if (!this.localPlaybackContext || this.localPlaybackContext.state === "closed") {
                this.localPlaybackContext = new AudioContextClass();
            }
            await this.localPlaybackContext.resume();
            if (this.localPlaybackContext.state !== "running") {
                throw new Error("audio bloqueado; toca el altavoz otra vez");
            }
            if (!this.localPlaybackAnalyser) {
                this.localPlaybackAnalyser = this.localPlaybackContext.createAnalyser();
                this.localPlaybackAnalyser.fftSize = 32;
                this.localPlaybackAnalyser.smoothingTimeConstant = 0.35;
                this.connectVoiceOutput();
            }
            // The analyser used by the Voicebox must belong to this same context.
            this.analyser = this.localPlaybackAnalyser;
            const decoded = await this.localPlaybackContext.decodeAudioData(audioBytes.slice(0));
            const source = this.localPlaybackContext.createBufferSource();
            source.buffer = decoded;
            source.connect(this.localPlaybackAnalyser);
            this.localBufferSource = source;
            const animation = this.animateVoicebox();
            const playbackComplete = new Promise((resolve, reject) => {
                const cleanup = () => {
                    source.onended = null;
                    if (this.localBufferSource === source) this.localBufferSource = null;
                    if (this.localPlaybackCancel === cancel) this.localPlaybackCancel = null;
                    return this.clearVoicebox(animation);
                };
                const ended = () => { const current = cleanup(); if (last && current) this.setButtonState("listening"); resolve(); };
                const cancel = () => {
                    try { source.stop(); } catch (_) {}
                    cleanup();
                    reject(new DOMException("Conversación cancelada", "AbortError"));
                };
                this.localPlaybackCancel = cancel;
                source.onended = ended;
                this.setButtonState("speaking");
                // PREX theme: the voicebox plays a 260 ms ignition when an answer begins;
                // the first words wait for it instead of talking over it.
                const ignitionDelay = first && ["prex", "karr"].includes(document.documentElement.dataset.theme) ? 0.26 : 0;
                source.start(ignitionDelay ? this.localPlaybackContext.currentTime + ignitionDelay : 0);
            });
            await playbackComplete;
        }

        narrativeChunks(text) {
            const source = String(text || "").replace(/\s+/g, " ").trim();
            if (!source) return [];
            const sentences = source.match(/[^.!?¿¡]+[.!?]*/g) || [source];
            const chunks = [];
            let current = "";
            for (const sentence of sentences.map((item) => item.trim()).filter(Boolean)) {
                const candidate = current ? `${current} ${sentence}` : sentence;
                if (candidate.length <= 360) {
                    current = candidate;
                } else {
                    if (current) chunks.push(current);
                    if (sentence.length <= 360) {
                        current = sentence;
                    } else {
                        for (let i = 0; i < sentence.length; i += 320) chunks.push(sentence.slice(i, i + 320).trim());
                        current = "";
                    }
                }
            }
            if (current) chunks.push(current);
            return chunks;
        }

        async speakNarrative(text) {
            const chunks = this.narrativeChunks(text);
            for (const chunk of chunks) {
                if (!this.localConversationActive) throw new DOMException("Conversación cancelada", "AbortError");
                await this.speakLocally(chunk);
            }
        }

        async handleEvent(event) {
            if (this.localMode && [
                "session.created", "response.created", "response.output_text.delta",
                "response.output_text.done", "response.done", "error",
            ].includes(event.type)) {
                console.info("PREX local event:", event.type, event);
            }
            if (event.type === "input_audio_buffer.speech_started") this.setButtonState("listening");
            else if (event.type === "input_audio_buffer.speech_stopped") this.setButtonState("thinking");
            else if (event.type === "response.output_audio_transcript.delta") this.setButtonState("speaking");
            else if (event.type === "response.created" && this.localMode) this.localTextBuffer = "";
            else if (event.type === "response.output_text.delta" && this.localMode) {
                this.localTextBuffer += event.delta || "";
                this.setButtonState("thinking");
            }
            else if (event.type === "response.output_text.done" && this.localMode && !this.localTextBuffer) {
                this.localTextBuffer = event.text || "";
            }
            else if (event.type === "response.done") {
                const calls = (event.response?.output || []).filter((item) => item.type === "function_call");
                if (this.localMode && !this.localTextBuffer.trim()) {
                    this.localTextBuffer = (event.response?.output || [])
                        .filter((item) => item.type === "message")
                        .flatMap((item) => item.content || [])
                        .filter((part) => part.type === "output_text" || part.type === "text")
                        .map((part) => part.text || part.transcript || "")
                        .join("")
                        .trim();
                }
                if (calls.length) {
                    this.setButtonState("thinking");
                    for (const call of calls) await this.executeToolCall(call);
                } else if (this.localMode && this.localTextBuffer.trim()) {
                    const text = this.localTextBuffer;
                    this.localTextBuffer = "";
                    fetch("/api/voicebox/assistant-text", {
                        method: "POST",
                        headers: { "Content-Type": "application/json" },
                        body: JSON.stringify({ language: this.language, text }),
                    }).catch(() => {});
                    try {
                        await this.speakLocally(text);
                    } catch (error) {
                        console.error("PREX voz local:", error);
                        const detail = String(error?.message || error || "desconocido").slice(0, 90);
                        showModeLabel(`LOCAL VOICE ERROR: ${detail}`, true);
                        this.setButtonState("idle"); // Never switch to paid audio because local synthesis failed.
                    }
                } else {
                    this.setButtonState("listening");
                }
            }
            else if (event.type === "error") console.error("PREX Realtime:", event.error || event);
        }

        async executeToolCall(call) {
            if (!call.call_id || this.handledToolCalls.has(call.call_id)) return;
            this.handledToolCalls.add(call.call_id);

            let args = {};
            try {
                args = call.arguments ? JSON.parse(call.arguments) : {};
            } catch (_) {
                args = {};
            }

            let output;
            try {
                const response = await fetch("/api/realtime/tool", {
                    method: "POST",
                    headers: { "Content-Type": "application/json" },
                    body: JSON.stringify({ name: call.name, arguments: args }),
                });
                output = await response.json();
                if (!response.ok && !output.error) output.error = "No se pudo ejecutar el comando";
                if (response.ok && output.result?.client_action) {
                    output.result = await this.executeBrowserAction(output.result);
                    output.ok = output.result.ok;
                }
            } catch (_) {
                output = { ok: false, error: "No se pudo contactar con el servidor PREX" };
            }

            if (this.dataChannel?.readyState !== "open") return;
            this.dataChannel.send(JSON.stringify({
                type: "conversation.item.create",
                item: {
                    type: "function_call_output",
                    call_id: call.call_id,
                    output: JSON.stringify(output),
                },
            }));
            this.dataChannel.send(JSON.stringify({ type: "response.create" }));
        }

        async executeBrowserAction(action) {
            if (action?.client_action === "music") return await window.PrexMusic.execute(action);
            if (action?.client_action === "whatsapp_reply") {
                // Sent by the app with the notification's own «Responder», after the driver's «sí».
                const bridge = window.PrexAndroid, en = this.language === "en";
                if (!bridge || typeof bridge.whatsappResponder !== "function") {
                    return { ok: false, message: en ? "I cannot reply on WhatsApp from here: it needs the phone app."
                        : "Desde aquí no puedo contestar WhatsApp: hace falta la app del móvil." };
                }
                let ok = false;
                try { ok = bridge.whatsappResponder(String(action.key || ""), String(action.text || "")); } catch (_) {}
                if (en) return ok ? { ok: true, message: `Sent to ${action.nombre || "WhatsApp"}.` }
                    : { ok: false, message: "I could not send it: the notification is gone. Reply from the phone." };
                return ok ? { ok: true, message: `Enviado a ${action.nombre || "WhatsApp"}.` }
                          : { ok: false, message: "No he podido enviarlo: la notificación ya no está. Contesta desde el móvil." };
            }
            if (action?.client_action === "dial") {
                // Opens the phone's dialler with the number ready; the call itself is pressed by hand.
                window.location.href = "tel:" + String(action.number || "112").replace(/[^0-9+]/g, "");
                return { ok: true, message: "Marcando el uno uno dos. Pulsa llamar." };
            }
            if (action?.client_action === "turbine") {
                const effect = window.PrexVehicleEffects;
                if (!effect) return { ok: false, message: "El control de turbina no está disponible." };
                if (action.action === "activate") return effect.activateTurbine();
                if (action.action === "deactivate") return effect.deactivateTurbine();
            }
            if (action?.client_action === "radar") {
                const effect = window.PrexVehicleEffects;
                if (!effect) return { ok: false, message: "El control de radar no está disponible." };
                if (action.action === "activate") return effect.activateRadar();
                if (action.action === "deactivate") return effect.deactivateRadar();
            }
            if (action?.client_action === "language") {
                const language = this.setLanguage(action.language);
                return { ok: true, message: (LANGUAGE_NAMES[language] || LANGUAGE_NAMES.es).activado };
            }
            if (action?.client_action === "profile") {
                const profile = await this.setLocalProfile(action.profile);
                return { ok: true, message: profile === "kitt" ? "KITT activado." : conNombre("PREX activado.") };
            }
            if (action?.client_action === "prexpilot" && action.action === "prepare") {
                // «Prepara auto»: la app de PREX lo pasa por Wi-Fi al P30 de PrexPilot, que despierta cámara y modelo
                // y da dos tonos cuando está listo. Solo despierta; engancha el doble tirón.
                const bridge = window.PrexAndroid;
                if (!bridge?.prexPilotPrepare) return { ok: true, delivered: false, message: "Desde aquí no llego a PrexPilot. Usa el doble tirón." };
                const sent = bridge.prexPilotPrepare();
                return sent
                    ? { ok: true, delivered: true, message: "Preparando el auto. Con los dos tonos, doble tirón." }
                    : { ok: true, delivered: false, message: "PrexPilot no responde. Usa el doble tirón." };
            }
            if (action?.client_action === "prexpilot" && (action.action === "cruise_on" || action.action === "cruise_off")) {
                // Crucero adaptativo de PrexPilot (mueve la velocidad fijada).
                const bridge = window.PrexAndroid, on = action.action === "cruise_on";
                if (!bridge?.prexPilotCruise) return { ok: true, delivered: false, message: "Falta actualizar la aplicación para mandárselo a PrexPilot. Está en sus Opciones." };
                const sent = bridge.prexPilotCruise(on);
                // El botón ACC del voicebox enseña lo mismo que se le ha mandado al P30.
                const acc = document.getElementById("btn-acc");
                if (sent && acc) { acc.classList.toggle("active", on); acc.classList.toggle("inactive", !on); }
                return sent
                    ? { ok: true, delivered: true, message: on ? "Crucero adaptativo activado. Con tu crucero puesto, ajusto la velocidad al coche de delante." : "Crucero adaptativo desactivado." }
                    : { ok: true, delivered: false, message: "PrexPilot no responde." };
            }
            if (action?.client_action === "prexpilot" && (action.action === "volante_reset" || action.action === "volante_calibra")) {
                // PrexPilot 2.14: «PREX, reset» vuelve al volante bueno; «PREX, calibra» lo mide con el GPS.
                const bridge = window.PrexAndroid, calibra = action.action === "volante_calibra";
                if (!bridge?.prexPilotVolante) return { ok: true, delivered: false, message: "Falta actualizar la aplicación de PREX para mandárselo a PrexPilot. Está en sus Opciones." };
                const sent = bridge.prexPilotVolante(calibra);
                return sent
                    ? { ok: true, delivered: true, message: calibra ? "Calibrando el volante. Conduce recto a más de cincuenta unos minutos." : "Volante al valor bueno, más cero coma doce." }
                    : { ok: true, delivered: false, message: "PrexPilot no responde." };
            }
            if (action?.client_action === "prexpilot" && /^distancia_[123]$/.test(action.action || "")) {
                // PrexPilot 2.23: «PREX, distancia corta/media/larga» del adaptativo.
                const bridge = window.PrexAndroid, n = Number(action.action.slice(-1));
                const nombre = ["", "corta", "media", "larga"][n];
                if (!bridge?.prexPilotDistancia) return { ok: true, delivered: false, message: "Falta actualizar la aplicación de PREX para mandárselo a PrexPilot. Está en sus Opciones." };
                return bridge.prexPilotDistancia(n)
                    ? { ok: true, delivered: true, message: `Distancia ${nombre} con el coche de delante.` }
                    : { ok: true, delivered: false, message: "PrexPilot no responde." };
            }
            if (action?.client_action === "voicebox_button") {
                const effect = window.PrexVehicleEffects;
                if (!effect) return { ok: false, message: "El Voicebox no está disponible." };
                return effect.pressButton(action.button);
            }
            return { ok: false, message: "Acción del Voicebox desconocida." };
        }

        reportVoiceboxAction(action, result) {
            fetch("/api/voicebox/action-result", {
                method: "POST",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({ action, result }),
            }).catch(() => {});
        }

        // La voz pasa por su propia ganancia DESPUÉS del analizador, así los LEDs no cambian con el volumen.
        connectVoiceOutput() {
            const ctx = this.localPlaybackContext;
            const gain = ctx.createGain();
            gain.gain.value = window.PrexVolumes ? window.PrexVolumes.get("voice") : 1;
            this.localPlaybackAnalyser.connect(gain);
            gain.connect(ctx.destination);
            this.localVoiceGain = gain;
            if (!this.voiceVolumeListener) {
                this.voiceVolumeListener = (e) => {
                    if (e.detail.kind === "voice" && this.localVoiceGain) this.localVoiceGain.gain.value = e.detail.value;
                };
                window.addEventListener("prex-volume", this.voiceVolumeListener);
            }
        }

        attachVoiceboxAnalyser(stream) {
            const AudioContextClass = window.AudioContext || window.webkitAudioContext;
            if (!AudioContextClass) return;
            this.audioContext?.close().catch(() => {});
            this.audioContext = new AudioContextClass();
            this.analyser = this.audioContext.createAnalyser();
            this.analyser.fftSize = 32;
            this.analyser.smoothingTimeConstant = 0.35;
            this.audioContext.createMediaStreamSource(stream).connect(this.analyser);
            this.animateVoicebox();
        }

        stopVoiceboxAnimation(expected) {
            if (expected !== undefined && this.voiceboxAnimation !== expected) return false;
            this.voiceboxAnimation = null;
            if (this.animationFrame != null) cancelAnimationFrame(this.animationFrame);
            this.animationFrame = null;
            return true;
        }

        animateVoicebox() {
            this.stopVoiceboxAnimation();
            if (!this.analyser) return null;
            const generation = {};
            this.voiceboxAnimation = generation;
            const analyser = this.analyser;
            const values = new Uint8Array(analyser.frequencyBinCount);
            const render = () => {
                if (this.voiceboxAnimation !== generation) return;
                if (this.analyser !== analyser) { this.stopVoiceboxAnimation(generation); return; }
                analyser.getByteFrequencyData(values);
                const level = this.normalizeVoiceboxLevel(Math.max(...values), "speech");
                this.updateColumn("centralColumn", level);
                this.updateColumn("firstColumn", this.kittSideLevel(level));
                this.updateColumn("thirdColumn", this.kittSideLevel(level));
                this.animationFrame = requestAnimationFrame(render);
            };
            render();
            return generation;
        }

        // While listening, the microphone meter repaints the voicebox every frame. A button effect (OIL TEMP, MPI…)
        // owns the LEDs while it plays (~2 s): its own sound comes back through the microphone and counts as
        // speech, so not even "someone speaks" may paint over it. The voicebox's music gives way only to real
        // speech.
        microphoneMayDrawVoicebox(speechStarted, music) {
            try { if (window.PrexVehicleEffects?.ledsBusy?.()) return false; } catch (_) {}
            return speechStarted || music <= 0.005;
        }

        normalizeVoiceboxLevel(rawLevel, source = "default") {
            const raw = Math.max(0, Number(rawLevel) || 0);
            const sensitivity = Math.min(10, Math.max(1,
                Number(document.getElementById("sensitivity")?.value || 5)
            ));
            const previous = this.voiceboxLevelState.get(source) || {
                reference: 64, noise: 2, output: 0,
            };

            // Learn the source's useful range gradually.  In particular, do not
            // allow a single sample to become the reference level: that made a
            // quiet voice look fully saturated on its first syllable.
            const noise = raw < previous.reference * 0.22
                ? previous.noise + (raw - previous.noise) * 0.025
                : previous.noise * 0.998;
            const floor = Math.max(1.5, noise);
            const reference = raw > previous.reference
                ? previous.reference + (raw - previous.reference) * 0.04
                : Math.max(floor * 7, previous.reference * 0.998);

            // Sensitivity controls the ceiling continuously: low values leave
            // headroom, high values progressively use more of the Voicebox.
            // Escala 0-255 de updateColumn: con 55+18*s el maximo (145 con s=5)
            // solo encendia la mitad de la columna. Ahora s=5 llega a ~230 en picos
            // en la columna CENTRAL; las laterales usan nivel/1.5 (~60 % de altura),
            // como el voicebox de KITT: solo el centro sube casi hasta arriba.
            const targetPeak = 120 + sensitivity * 22;
            const normalized = Math.max(0, Math.min(1, (raw - floor) / Math.max(1, reference - floor)));
            const desired = normalized < 0.025 ? 0 : Math.pow(normalized, 0.72) * targetPeak;
            // Original: sube y baja ~4 segmentos/fotograma a 30 fps, sin retener picos.
            const smoothing = desired > previous.output ? 0.85 : 0.65;
            const output = previous.output + (desired - previous.output) * smoothing;
            this.voiceboxLevelState.set(source, { reference, noise, output });
            return output;
        }

        // Columnas laterales del voicebox de KITT, medidas fotograma a fotograma en el voicebox
        // original (video de referencia del conductor, 214 s a 30 fps): las laterales siguen
        // apagadas hasta que la central supera ~7 de sus 20 segmentos y después crecen 1,5
        // segmentos por cada segmento central, hasta casi igualarla en los picos (17,8 de 19). En
        // escala 0-255 (12,75 por segmento): lateral = 1,5*central - 134.
        kittSideLevel(level) {
            return Math.max(0, Math.min(255, 1.5 * (Number(level) || 0) - 134));
        }

        updateColumn(id, level) {
            const leds = document.querySelectorAll(`#${id} .led`);
            const half = Math.floor(leds.length / 2);
            leds.forEach((led, index) => {
                const distance = Math.min(Math.abs(index - half) + 1, Math.abs(index - (half + 1)) + 1);
                const active = level > distance * (255 / half);
                led.classList.toggle("active", active);
                led.style.opacity = active ? 1 : 0.1;
            });
        }

        clearVoicebox(expected) {
            if (!this.stopVoiceboxAnimation(expected)) return false;
            this.voiceboxLevelState.clear();
            // Only the original columns: the twin panel of voicebox-prex.js paints itself.
            document.querySelectorAll("#voicebox > .column .led").forEach((led) => {
                led.classList.remove("active");
                led.style.opacity = 0.1;
            });
            return true;
        }

        setKinectLedForState(state) {
            const mode = KINECT_LED_BY_STATE[state] || "green";
            this.setKinectLed(mode);
        }

        setKinectLed(mode) {
            if (!mode || mode === this.kinectLedMode || mode === this.kinectLedPending) return;
            this.kinectLedPending = mode;
            fetch("/api/vision/led", {
                method: "POST",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({ mode }),
                keepalive: true,
            }).then((response) => {
                if (response.ok) {
                    this.kinectLedMode = mode;
                    console.info("PREX Kinect LED:", mode);
                }
            }).catch(() => {
                // El LED es un indicador auxiliar: nunca debe interrumpir voz o IA.
            }).finally(() => {
                if (this.kinectLedPending === mode) this.kinectLedPending = null;
            });
        }

        // When PREX's voice is cut while it is still speaking, say who cut it in the server log («Voicebox
        // navegador: accion=voz-cortada»).
        noteVoiceCut(reason) {
            if (this.voiceState !== "speaking") return;
            this.reportVoiceboxAction({ client_action: "voz-cortada", action: reason },
                { ok: false, message: `${reason} | conversación ${this.localConversationActive ? "abierta" : "cerrada"} | ${document.hidden ? "página oculta" : "visible"}` });
        }

        setButtonState(state) {
            this.voiceState = state;
            if (state === "speaking" && this.onSpeaking) { try { this.onSpeaking(); } catch (_) {} }
            const button = document.getElementById("useMicrophone");
            if (!button) return;
            const labels = {
                idle: "PREX: iniciar conversacion",
                connecting: "PREX: conectando",
                listening: "PREX: escuchando",
                thinking: "PREX: pensando",
                speaking: "PREX: hablando",
                synthesizing: "PREX: generando voz",
                transcribing: "PREX: transcribiendo",
                error: "PREX: error",
            };
            button.title = conNombre(labels[state] || labels.idle);
            button.textContent = "🔉";
            button.dataset.voiceState = state;
            this.setKinectLedForState(state);
            button.classList.toggle("active", state !== "idle");
            button.classList.toggle("inactive", state === "idle");
        }

        toggleDebugMode() {
            this.debugMode = !this.debugMode;
            localStorage.setItem(DEBUG_STORAGE_KEY, String(this.debugMode));
            return this.debugMode;
        }
    }

    class PrexMusicPlayer {
        constructor() {
            this.audio = new Audio();
            this.audio.preload = "metadata";
            this.audio.playsInline = true;
            this.queue = [];
            this.index = -1;
            this.commandVersion = 0;
            this.activeSession = false;
            this.context = null;
            this.analyser = null;
            this.animationFrame = null;
            this.audio.addEventListener("ended", () => this.execute({ action: "next" }));
            this.ducked = false;
            const vols = window.PrexVolumes;
            this.audio.volume = vols ? vols.get("music") : 1;
            this.volumeBeforeDuck = this.audio.volume;
            // ALT + MPI moves the music's own level; while ducked it applies when the turn ends.
            window.addEventListener("prex-volume", (e) => {
                if (e.detail.kind !== "music") return;
                if (this.ducked) { this.volumeBeforeDuck = e.detail.value; this.audio.volume = Math.min(e.detail.value, 0.12); }
                else this.audio.volume = e.detail.value;
            });
        }

        // Chromium 156 rejects play() with AbortError "media was removed from the document" for an Audio()
        // that is not in the page, yet the song does start. A moment later the element itself says whether
        // it plays.
        async playAudio() {
            try {
                await this.audio.play();
            } catch (error) {
                if (!error || error.name !== "AbortError") throw error;
                await new Promise((resolve) => setTimeout(resolve, 300));
                if (this.audio.paused) throw error;
            }
        }

        // RMS of what the voicebox's music is playing right now (0 when paused): the voice detector
        // subtracts the part of it that reaches the microphone, so a loud song is not taken for speech.
        outputLevel() {
            if (!this.analyser || this.audio.paused) return 0;
            const buf = this.levelBuffer || (this.levelBuffer = new Uint8Array(this.analyser.fftSize));
            this.analyser.getByteTimeDomainData(buf);
            let sum = 0;
            for (const v of buf) { const n = (v - 128) / 128; sum += n * n; }
            return Math.sqrt(sum / buf.length);
        }

        // While the driver speaks and PREX answers, the voicebox's own music drops to a whisper so
        // the order is heard and so is the answer; it comes back when the turn ends. No call mode
        // involved.
        duck(on) {
            if (on && !this.ducked) {
                this.ducked = true;
                this.volumeBeforeDuck = this.audio.volume;
                this.audio.volume = Math.min(this.audio.volume, 0.12);
            } else if (!on && this.ducked) {
                this.ducked = false;
                this.audio.volume = this.volumeBeforeDuck;
            }
        }

        normalize(value) {
            return String(value || "").normalize("NFD")
                .replace(/[\u0300-\u036f]/g, "").toLowerCase();
        }

        async catalog() {
            const response = await fetch("/api/music/catalog", { cache: "no-store" });
            if (!response.ok) throw new Error("No se pudo leer la biblioteca musical");
            const payload = await response.json();
            return payload.tracks || [];
        }

        shuffled(items) {
            const result = [...items];
            for (let i = result.length - 1; i > 0; i -= 1) {
                const j = Math.floor(Math.random() * (i + 1));
                [result[i], result[j]] = [result[j], result[i]];
            }
            return result;
        }

        async execute(command) {
            const version = ++this.commandVersion;
            try {
                const action = command.action;
                if (action === "play" || action === "favorite") {
                    this.activeSession = true;
                    this.syncEgtButton();
                    return action === "play" ? await this.playSelection(command, version) : await this.playFavorite(version, command.profile);
                }
                if (action === "pause") {
                    this.audio.pause();
                    this.activeSession = false;
                    this.syncEgtButton();
                    this.stopAnimation();
                    return { ok: true, message: "Musica pausada." };
                }
                if (action === "resume") {
                    if (!this.audio.src) return { ok: false, message: "No hay musica para continuar." };
                    await this.playAudio();
                    if (version !== this.commandVersion) return { ok: false, message: "Orden musical cancelada." };
                    this.activeSession = true;
                    this.syncEgtButton();
                    this.startAnimation();
                    return { ok: true, message: `Continua ${this.currentTitle()}.` };
                }
                if (action === "next") return await this.next();
                if (action === "previous") return await this.previous();
                if (action === "stop") {
                    this.audio.pause();
                    this.audio.currentTime = 0;
                    this.activeSession = false;
                    this.syncEgtButton();
                    this.stopAnimation();
                    return { ok: true, message: "Musica detenida." };
                }
                return { ok: false, message: "Orden musical desconocida." };
            } catch (error) {
                if (version !== this.commandVersion) return { ok: false, message: "Orden musical cancelada." };
                this.audio.pause();
                this.activeSession = false;
                this.syncEgtButton();
                this.stopAnimation();
                console.error("PREX Music:", error);
                return { ok: false, message: error.message || "No se pudo reproducir la musica." };
            }
        }

        async playSelection(command, version = this.commandVersion) {
            let tracks = await this.catalog();
            if (version !== this.commandVersion) return { ok: false, message: "Orden musical cancelada." };
            const category = this.normalize(command.category);
            const query = this.normalize(command.query);
            if (category) tracks = tracks.filter((track) => this.normalize(track.category) === category);
            if (query) tracks = tracks.filter((track) => this.normalize(track.title).includes(query));
            if (!tracks.length) throw new Error("No encontre esa musica en la biblioteca.");
            this.queue = command.shuffle ? this.shuffled(tracks) : tracks;
            this.index = 0;
            return await this.playCurrent(version);
        }

        async playFavorite(version = this.commandVersion, profile = "prex") {
            const tracks = await this.catalog();
            if (version !== this.commandVersion) return { ok: false, message: "Orden musical cancelada." };
            // Each voice's own favourite (KARR: The Red Eye Remains); PREX's when that voice has none.
            const favorite = tracks.find((track) => (track.favorite_of || []).includes(profile)) || tracks.find((track) => track.favorite);
            if (!favorite) throw new Error("No encontre la cancion favorita de PREX.");
            const rest = tracks.filter((track) => track.category === favorite.category && track.url !== favorite.url);
            this.queue = [favorite, ...rest];
            this.index = 0;
            return await this.playCurrent(version);
        }

        async playCurrent(version = this.commandVersion) {
            const track = this.queue[this.index];
            if (!track) return { ok: false, message: "La cola musical esta vacia." };
            this.audio.src = track.url;
            await this.playAudio();
            if (version !== this.commandVersion) return { ok: false, message: "Orden musical cancelada." };
            this.activeSession = true;
            this.syncEgtButton();
            this.startAnimation();
            return { ok: true, title: track.title, category: track.category, message: `Reproduciendo ${track.title}.` };
        }

        async next() {
            if (!this.queue.length) return { ok: false, message: "No hay una cola musical activa." };
            this.index = (this.index + 1) % this.queue.length;
            return await this.playCurrent();
        }

        async previous() {
            if (!this.queue.length) return { ok: false, message: "No hay una cola musical activa." };
            this.index = (this.index - 1 + this.queue.length) % this.queue.length;
            return await this.playCurrent();
        }

        currentTitle() {
            return this.queue[this.index]?.title || "la musica";
        }

        // Sent with every question so PREX, KITT and KARR know what is playing, paused or not.
        nowPlaying() {
            const track = this.activeSession ? this.queue[this.index] : null;
            return track ? { title: track.title, category: track.category, playing: !this.audio.paused } : null;
        }

        syncEgtButton() {
            const button = document.getElementById("btn-egt");
            if (!button) return;
            button.classList.toggle("active", this.activeSession);
            button.classList.toggle("inactive", !this.activeSession);
        }

        startAnimation() {
            if (!this.context) {
                const AudioContextClass = window.AudioContext || window.webkitAudioContext;
                if (!AudioContextClass) return;
                this.context = new AudioContextClass();
                this.analyser = this.context.createAnalyser();
                this.analyser.fftSize = 32;
                this.analyser.smoothingTimeConstant = 0.4;
                const source = this.context.createMediaElementSource(this.audio);
                source.connect(this.analyser);
                this.analyser.connect(this.context.destination);
            }
            this.context.resume().catch(() => {});
            if (this.animationFrame) return;
            const values = new Uint8Array(this.analyser.frequencyBinCount);
            const render = () => {
                if (!this.analyser || this.audio.paused) {
                    this.animationFrame = null;
                    return;
                }
                this.analyser.getByteFrequencyData(values);
                // Use the original voicebox scale so music and the existing
                // animations always obey the same, proven sensitivity limits.
                // Mean energy, not the loudest bin: in almost any song some bin (bass, kick) sits near
                // the top all the time, so the maximum barely moved and the columns stayed full and still.
                let sum = 0;
                for (const v of values) sum += v;
                const energy = sum / values.length;
                // Mastered songs keep an almost constant mean level, so the voicebox (KARR above all,
                // whose jaws hold peaks) stayed open. Show what rises above the song's own recent
                // average instead: the columns then pulse with the beat and the phrasing.
                this.slowEnergy = this.slowEnergy == null ? energy : this.slowEnergy * 0.97 + energy * 0.03;
                const level = window.PrexRealtime.normalizeVoiceboxLevel(
                    Math.max(0, energy - this.slowEnergy * 0.8) * 4, "music"
                );
                window.PrexRealtime.updateColumn("centralColumn", level);
                window.PrexRealtime.updateColumn("firstColumn", window.PrexRealtime.kittSideLevel(level));
                window.PrexRealtime.updateColumn("thirdColumn", window.PrexRealtime.kittSideLevel(level));
                this.animationFrame = requestAnimationFrame(render);
            };
            render();
        }

        stopAnimation() {
            if (this.animationFrame) cancelAnimationFrame(this.animationFrame);
            this.animationFrame = null;
            this.visualLevel = 0;
            if (!window.PrexRealtime.voiceboxAnimation) window.PrexRealtime.clearVoicebox();
        }
    }

    window.prexNotice = (text) => showModeLabel(text);   // used by prex-retry.js
    window.PrexRealtime = new PrexRealtimeClient();
    // Road warnings (radars, speed limit; server app/prex_avisos_ruta.py): asked every 2 s. While the
    // voicebox listens they wait for a gap in the conversation; otherwise they are said at once.
    (function roadWarnings() {
        let last = 0, busy = false, waPending = [], waState = "", waTick = 0;
        window.setInterval(async () => {
            if (busy) return;
            busy = true;
            try {
                // WhatsApp messages the app saw (app 1.0.12+); the server turns them into «¿te lo leo?». Kept until
                // the server has them (it drops repeats by id); the state is only counters, for the log.
                const bridge = window.PrexAndroid;
                if (bridge && typeof bridge.whatsappNuevos === "function") {
                    try { waPending = waPending.concat(JSON.parse(bridge.whatsappNuevos() || "[]")).slice(-30); } catch (_) {}
                    let estado = "app 1.0.12";
                    if (typeof bridge.whatsappEstado === "function" && waTick++ % 5 === 0) {
                        try { estado = bridge.whatsappEstado(); } catch (_) {}
                    } else if (waState) estado = waState;
                    // The same state goes again every minute: after a restart the server would not know it.
                    if (waPending.length || estado !== waState || waTick % 30 === 1) {
                        const sent = waPending.length;
                        const r = await fetch("/api/whatsapp/nuevos", { method: "POST", headers: { "Content-Type": "application/json" },
                            body: JSON.stringify({ mensajes: waPending, estado }), cache: "no-store" }).catch(() => null);
                        if (r && r.ok) { waPending = waPending.slice(sent); waState = estado; }
                    }
                }
                // Worded for the profile that will say it; a question stays pending for that profile only.
                const profile = window.PrexRealtime?.localProfile || "prex";
                const response = await fetch(`/api/avisos?desde=${last}&perfil=${encodeURIComponent(profile)}&idioma=${encodeURIComponent(window.PrexRealtime?.language || "es")}`, { cache: "no-store" });
                if (!response.ok) return;
                const data = await response.json();
                for (const warning of data.avisos || []) {
                    last = Math.max(last, warning.id);
                    const rt = window.PrexRealtime;
                    if (!rt || !warning.texto) continue;
                    // Each warning leaves a line in the server log.
                    const where = `${window.PrexAndroid ? "app" : "navegador"}${document.hidden ? " oculto" : ""}`;
                    const report = (state, ok, why) => rt.reportVoiceboxAction(
                        { client_action: "aviso", action: state }, { ok, message: `${where} | ${warning.texto}${why ? " | " + why : ""}` });
                    if (rt.localConversationActive) {
                        rt.pendingAnnouncement = rt.pendingAnnouncement ? `${rt.pendingAnnouncement} ${warning.texto}` : warning.texto;
                        report("en cola", true, "");
                    } else {
                        // Other apps' music (Spotify) lowers while the warning is said. Lowered when the voice actually
                        // starts (setButtonState «speaking»), not during the synthesis.
                        const duck = (on) => { try { window.PrexAndroid?.duckOthers?.(on); } catch (_) {} };
                        rt.onSpeaking = () => duck(true);
                        try {
                            await rt.speakLocally(warning.texto);
                            rt.noteAnnouncement(warning.texto);
                            report("dicho", true, "");
                            // A question («¿te caliento el asiento?») is answered hands-free: one listening turn by
                            // itself, then back to idle (as the Tesla entry code does).
                            if (warning.pregunta && rt.brainMode === "lmstudio" && !rt.localConversationActive && !rt.micYielded) {
                                rt.answerAutoListen = true;
                                rt.localConversationActive = true;
                                rt.startLMStudioTurn();
                            }
                        } catch (error) {
                            report("no dicho", false, String(error?.message || error));
                        } finally {
                            rt.onSpeaking = null;
                            duck(false);
                        }
                        rt.setButtonState("idle");
                    }
                }
            } catch (_) { /* no coverage: the next round asks again */ }
            finally { busy = false; }
        }, 2000);
    })();
    window.PrexMic = { yieldTo: (yielded, reason) => window.PrexRealtime.yieldMicrophone(yielded, reason) };
    // Tell the driver when a Tesla is waiting at the entry screen (no speech: it would be heard
    // by the microphone and taken for an answer).
    let teslaWaiting = false;
    window.setInterval(() => {
        let waiting = false;
        try { waiting = !!(window.PrexAndroid && window.PrexAndroid.voiceEntryPending()); } catch (_) { waiting = false; }
        const client = window.PrexRealtime;
        if (waiting && !teslaWaiting) {
            showModeLabel("TESLA: LEE EL CÓDIGO DE LA PANTALLA");
            // Hands-free entry: listen by itself while the code waits, then stop again. The driver
            // should not have to touch the phone. Only the voicebox that holds the microphone.
            if (client && client.brainMode === "lmstudio" && !client.localConversationActive && !client.micYielded) {
                client.entryAutoListen = true;
                client.localConversationActive = true;
                client.startLMStudioTurn();
            }
        }
        if (!waiting && teslaWaiting && client && client.entryAutoListen) {
            client.entryAutoListen = false;
            if (client.localConversationActive) client.stop();
        }
        teslaWaiting = waiting;
    }, 2000);

    document.addEventListener("DOMContentLoaded", () => {
        const altButton = document.getElementById("btn-alt");
        const speakerButton = document.getElementById("useMicrophone");
        const oilTempButton = document.getElementById("btn-oil-temp");
        const oilPressButton = document.getElementById("btn-oil-press");
        const fuelButton = document.getElementById("btn-fuel");
        const radarButton = document.getElementById("btn-radar");
        const accButton = document.getElementById("btn-acc");
        const egtButton = document.getElementById("btn-egt");
        if (!altButton || !speakerButton || !oilTempButton || !oilPressButton || !fuelButton || !radarButton || !accButton || !egtButton) return;

        let altArmedUntil = 0;
        altButton.addEventListener("click", () => {
            altArmedUntil = Date.now() + 3000;
            speakerButton.title = "ALT + altavoz: cambiar voz Realtime";
        }, true);

        speakerButton.addEventListener("click", async (event) => {
            if (Date.now() > altArmedUntil) return;
            event.preventDefault();
            event.stopImmediatePropagation();
            altArmedUntil = 0;
            try {
                // Por turnos, esas voces son las de OpenAI: con otra voz elegida el cambio no se oiría.
                if (window.PrexRealtime.localMode) {
                    const quien = await fetch("/api/local-tts/status", { cache: "no-store" }).then((r) => r.json()).catch(() => ({}));
                    if (quien.engine && quien.engine !== "OPENAI") {
                        if (quien.engine !== "MOVIL") { showModeLabel(`VOZ: ${quien.engine === "ELEVEN" ? "ELEVENLABS" : quien.engine} · SE CAMBIA EN AJUSTES`); return; }
                        const voces = ["voz1", "voz2", "voz3"];
                        const n = (voces.indexOf(localStorage.getItem("prex_voz_incluida") || (window.PrexRealtime.localProfile === "karr" ? "voz2" : "voz1")) + 1) % voces.length;
                        savePreference("prex_voz_incluida", voces[n]);
                        showModeLabel(`VOZ: LOCAL ${n + 1} DE 3…`);
                        // Se oye al momento, y el cartel dice quién la ha dicho de verdad.
                        const r = await fetch("/api/local-tts", { method: "POST", headers: { "Content-Type": "application/json" },
                            body: JSON.stringify({ text: `Esta es la voz ${["uno", "dos", "tres"][n]}.`, profile: window.PrexRealtime.localProfile, language: "es", voz_incluida: voces[n] }) });
                        if (!r.ok) { showModeLabel("NO HAY VOZ", true); return; }
                        mostrarVoz(r, true);
                        const muestra = new Audio(URL.createObjectURL(await r.blob()));
                        muestra.onended = () => URL.revokeObjectURL(muestra.src);
                        muestra.play().catch(() => {});
                        return;
                    }
                }
                const voice = await window.PrexRealtime.selectNextVoice();
                speakerButton.title = `Voz Realtime: ${voice}`;
                showVoiceLabel(voice);
                showModeLabel(`VOZ: OPENAI ${voice}`.toUpperCase());
                console.info(`PREX: voz Realtime cambiada a ${voice}`);
            } catch (error) {
                console.error("PREX: no se pudo cambiar la voz Realtime", error);
                speakerButton.title = "No se pudo cambiar la voz Realtime";
            }
        }, true);

        oilTempButton.addEventListener("click", async (event) => {
            if (Date.now() > altArmedUntil) return;
            event.preventDefault();
            event.stopImmediatePropagation();
            altArmedUntil = 0;
            try {
                const modeSound = new Audio("/static/private/silenton.mp3");
                modeSound.play().catch(() => {});
                const localEnabled = await window.PrexRealtime.toggleLocalMode();
                const profile = window.PrexRealtime.localProfile.toUpperCase();
                showModeLabel(localEnabled ? `${profile} LOCAL` : "OPENAI REALTIME");
                updatePermanentModeIndicator();
            } catch (error) {
                console.error("PREX: no se pudo cambiar el modo de voz", error);
                showModeLabel("LOCAL NO DISPONIBLE", true);
            }
        }, true);

        oilPressButton.addEventListener("click", async (event) => {
            if (Date.now() > altArmedUntil) return;
            event.preventDefault();
            event.stopImmediatePropagation();
            altArmedUntil = 0;
            try {
                const profile = await window.PrexRealtime.selectNextLocalProfile();
                showModeLabel(window.PrexRealtime.localMode
                    ? `${profile.toUpperCase()} LOCAL`
                    : `${profile.toUpperCase()} PREPARADO`);
                updatePermanentModeIndicator();
            } catch (error) {
                console.error("PREX: no se pudo cambiar el perfil local", error);
                showModeLabel("PERFIL LOCAL NO DISPONIBLE", true);
            }
        }, true);

        // ALT + FUEL changes FUEL's sound (turbine, V8); the brain moved to ALT + AUTO CRUISE.
        fuelButton.addEventListener("click", (event) => {
            if (Date.now() > altArmedUntil) return;
            event.preventDefault();
            event.stopImmediatePropagation();
            altArmedUntil = 0;
            if (window.PrexFuel) showModeLabel(`FUEL: ${window.PrexFuel.next()}`);
        }, true);

        document.getElementById("btn-auto-cruise")?.addEventListener("click", async (event) => {
            if (Date.now() > altArmedUntil) return;
            event.preventDefault();
            event.stopImmediatePropagation();
            altArmedUntil = 0;
            try {
                const brain = await window.PrexRealtime.toggleBrainMode();
                showModeLabel(brain === "lmstudio" ? "LM STUDIO LOCAL" : "OPENAI REMOTO");
                updatePermanentModeIndicator();
            } catch (error) {
                console.error("PREX: no se pudo cambiar el cerebro", error);
                showModeLabel("LM STUDIO NO DISPONIBLE", true);
            }
        }, true);

        radarButton.addEventListener("click", (event) => {
            if (Date.now() > altArmedUntil) return;
            event.preventDefault();
            event.stopImmediatePropagation();
            altArmedUntil = 0;
            const provider = window.PrexRealtime.selectNextSttProvider();
            showModeLabel(provider === "openai" ? "OIDO OPENAI" : "OIDO LOCAL");
        }, true);
        egtButton.addEventListener("click", async (event) => {
            if (Date.now() > altArmedUntil) return;
            event.preventDefault();
            event.stopImmediatePropagation();
            altArmedUntil = 0;
            const language = await window.PrexRealtime.selectNextLanguage();
            showModeLabel((LANGUAGE_NAMES[language] || LANGUAGE_NAMES.es).boton);
        }, true);
        // ALT + SAT COMM: own levels for music and turbine. ALT + MPI is taken (integration.js).
        const satButton = document.getElementById("selectMP3");
        const volumePanel = document.getElementById("volume-controls");
        if (satButton && volumePanel && window.PrexVolumes) {
            [["vol-music", "music"], ["vol-voice", "voice"], ["vol-turbine", "turbine"]].forEach(([id, kind]) => {
                const slider = document.getElementById(id);
                if (!slider) return;
                slider.value = Math.round(window.PrexVolumes.get(kind) * 100);
                slider.addEventListener("input", () => window.PrexVolumes.set(kind, slider.value / 100));
            });
            satButton.addEventListener("click", (event) => {
                if (Date.now() > altArmedUntil) return;
                event.preventDefault();
                event.stopImmediatePropagation();
                altArmedUntil = 0;
                const show = volumePanel.style.display === "none";
                volumePanel.style.display = show ? "block" : "none";
                showModeLabel(show ? "MICRO, MUSICA, VOZ Y MOTOR" : "VOLUMEN OCULTO");
            }, true);
        }
        accButton.addEventListener("click", (event) => {
            if (Date.now() > altArmedUntil) return;
            event.preventDefault();
            event.stopImmediatePropagation();
            altArmedUntil = 0;
            const enabled = window.PrexRealtime.toggleDebugMode();
            showModeLabel(enabled ? "DIAGNOSTICO DE VOZ ACTIVO" : "DIAGNOSTICO DE VOZ OCULTO");
        }, true);
        updatePermanentModeIndicator();
    });
    window.PrexMusic = new PrexMusicPlayer();
    // The Tesla window (Android VoiceboxCast) drops to 5 fps when nobody touches it; it asks this to
    // keep full rate while the LEDs really move: PREX speaking, music, or an animation running. OFF:
    // the cast is MJPEG over mobile data (~0.4 MB/s, 10.5 GB sent in three weeks); full rate during
    // music would double that. Kept until the Tesla draws the LEDs itself.
    window.PrexVoicebox = { busy: () => false };

    document.addEventListener("DOMContentLoaded", () => {
        const egtButton = document.getElementById("btn-egt");
        if (!egtButton) return;
        egtButton.title = "Reproducir musica aleatoria";
        egtButton.addEventListener("click", async () => {
            const wasActive = window.PrexMusic.activeSession;
            // Lit at once, undone below if it fails: waiting for the playlist and the first MP3 bytes over mobile
            // data would make the tap look ignored.
            egtButton.classList.toggle("active", !wasActive);
            egtButton.classList.toggle("inactive", wasActive);
            const result = await window.PrexMusic.execute(wasActive ? { action: "stop" } : {
                    action: "play",
                    category: "",
                    query: "",
                    shuffle: true,
                });
            egtButton.classList.toggle("active", result.ok && !wasActive);
            egtButton.classList.toggle("inactive", !result.ok || wasActive);
            if (!result.ok) {
                console.error("PREX Music:", result.message);
                // Sin red solo suena la música copiada al móvil (se copia con Wi‑Fi y el modo sin red encendido).
                if (window.prexSinRed === true) showModeLabel("SIN RED · AÚN NO HAY MÚSICA COPIADA EN EL MÓVIL");
            }
        });
    });
})();
