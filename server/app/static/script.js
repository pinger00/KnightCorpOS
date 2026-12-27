document.addEventListener('DOMContentLoaded', () => {

    console.log('🚀 DOMContentLoaded: Script combinado iniciado.');

    // =========================================================================
    // ====================== VARIABLES Y ELEMENTOS DEL DOM =====================
    // =========================================================================
    const columns = {
        firstColumn: document.getElementById('firstColumn'),
        centralColumn: document.getElementById('centralColumn'),
        thirdColumn: document.getElementById('thirdColumn')
    };

    const audioFileInput = document.getElementById('audioFile');
    const selectMP3Button = document.getElementById('selectMP3');
    const useMicrophoneButton = document.getElementById('useMicrophone');
    const sensitivitySlider = document.getElementById('sensitivity');

    // Botones principales
    const accButton = document.getElementById('btn-acc');
    const mpiButton = document.getElementById('btn-mpi');
    const radarButton = document.getElementById('btn-radar');
    const oil1TempButton = document.getElementById('btn-oil-temp');
    const fuelButton = document.getElementById('btn-fuel');

    // Botones de modos de conducción
    const pursuitButton = document.getElementById('btn-pursuit');
    const normalCruiseButton = document.getElementById('btn-normal-cruise');
    const autoCruiseButton = document.getElementById('btn-auto-cruise');

    // =========================================================================
    // ========================== ESTADOS Y OBJETOS =============================
    // =========================================================================
    let audioContexts = {};  // Diccionario para múltiples instancias de AudioContext
    let analysers = {};
    let sources = {};

    let isMicrophone = true;
    let sensitivity = sensitivitySlider.value;
    let isPlayingScanner = false;
    let isPlayingTurbine = false;
    let isPursuitActive = false;  // Para controlar el modo Pursuit
    let isSteeringAuto = false;

    let scanner, turbine, turbineOff, music, turbineGain = null;

    // =========================================================================
    // ======================== CREACIÓN DE LEDS (VOICEBOX) =====================
    // =========================================================================
    function createLEDs(column) {
        for (let i = 0; i < 20; i++) {
            const led = document.createElement('div');
            led.classList.add('led');
            column.appendChild(led);
        }
    }
    createLEDs(columns.firstColumn);
    createLEDs(columns.centralColumn);
    createLEDs(columns.thirdColumn);

    // =========================================================================
    // ====================== SENSIBILIDAD / LOCALSTORAGE =======================
    // =========================================================================
    sensitivitySlider.addEventListener('input', () => {
        sensitivity = sensitivitySlider.value;
        localStorage.setItem('sensitivity', sensitivity);
    });
    const savedSensitivity = localStorage.getItem('sensitivity');
    if (savedSensitivity) {
        sensitivity = savedSensitivity;
        sensitivitySlider.value = savedSensitivity;
    }

    // =========================================================================
    // =============== FUNCIÓN GENÉRICA PARA SONIDOS CORTOS (opcional) ==========
    // =========================================================================
    function playAudio(file) {
        const audio = new Audio(`../audio/${file}`);
        audio.crossOrigin = "anonymous";
        audio.play().then(() => {
            console.log(`🎵 ${file} reproduciéndose correctamente.`);
        }).catch(error => {
            console.error(`❌ Error al reproducir ${file}:`, error);
        });
    }

    // =========================================================================
    // ========================= VOICEBOX: playK1Sound ==========================
    // =========================================================================
    // Importante para la animación LED y el AudioContext con K1.mp3.
    function playK1Sound() {
        const audioContextKey = 'K1';
        if (audioContexts[audioContextKey]) {
            audioContexts[audioContextKey].close();
        }
        audioContexts[audioContextKey] = new (window.AudioContext || window.webkitAudioContext)();
        const audio = new Audio('../audio/K1.mp3');
        audio.crossOrigin = "anonymous";
        const track = audioContexts[audioContextKey].createMediaElementSource(audio);
        track.connect(audioContexts[audioContextKey].destination);
        audio.play();
    }

    // =========================================================================
    // =========================== VOICEBOX: Análisis ===========================
    // =========================================================================
    function setupAnalyser(audioContextKey) {
        analysers[audioContextKey] = audioContexts[audioContextKey].createAnalyser();
        analysers[audioContextKey].fftSize = 32;
        analysers[audioContextKey].smoothingTimeConstant = 0.3;
    }

    // Chromium 156 rejects play() with AbortError "media was removed from the document" for an Audio() that is
    // not in the page, yet the sound keeps playing through its AudioContext: treating that as the end would
    // switch the LEDs off at once. Only a real failure, or an element that really is paused, ends the effect;
    // 'ended' and 'error' still end it.
    function playEffectAudio(audio, finish) {
        audio.play().catch((error) => {
            if (error && error.name === 'AbortError') setTimeout(() => { if (audio.paused) finish(); }, 300);
            else finish();
        });
    }

    const ledAnimationFrames = new Map();

    function stopLEDAnimation(audioContextKey) {
        const current = ledAnimationFrames.get(audioContextKey);
        if (!current) return;
        ledAnimationFrames.delete(audioContextKey);
        if (current.frameId !== null) cancelAnimationFrame(current.frameId);
        if (ledAnimationFrames.size === 0) {
            Object.values(columns).forEach(column => {
                column.querySelectorAll('.led').forEach(led => {
                    led.style.opacity = 0.1;
                    led.classList.remove('active');
                });
            });
        }
    }

    function animateLEDs(audioContextKey) {
        stopLEDAnimation(audioContextKey);
        const current = { frameId: null };
        ledAnimationFrames.set(audioContextKey, current);
        const analyser = analysers[audioContextKey];
        const bufferLength = analyser.frequencyBinCount;
        const dataArray = new Uint8Array(bufferLength);

        function animate() {
            if (ledAnimationFrames.get(audioContextKey) !== current) return;
            if (audioContexts[audioContextKey]?.state === 'closed') {
                stopLEDAnimation(audioContextKey);
                return;
            }
            analyser.getByteFrequencyData(dataArray);

            function updateColumnLEDs(column, reducedMax) {
                const leds = column.querySelectorAll('.led');
                const half = Math.floor(leds.length / 2);

                leds.forEach((led, ledIndex) => {
                    const threshold = Math.min(
                        (Math.abs(ledIndex - half) + 1) * (255 / half),
                        (Math.abs(ledIndex - (half + 1)) + 1) * (255 / half)
                    );

                    if (reducedMax > threshold) {
                        led.classList.add('active');
                        led.style.opacity = 1;
                    } else {
                        led.classList.remove('active');
                        led.style.opacity = 0.1;
                    }
                });
            }

            const centralMax = Math.max(...dataArray);
            const centralAmplifiedMax = window.PrexRealtime
                ? window.PrexRealtime.normalizeVoiceboxLevel(centralMax, `effect-${audioContextKey}`)
                : centralMax * (sensitivity / 5);
            updateColumnLEDs(columns.centralColumn, centralAmplifiedMax);

            const reducedMax = centralAmplifiedMax / 1.5;
            updateColumnLEDs(columns.firstColumn, reducedMax);
            updateColumnLEDs(columns.thirdColumn, reducedMax);

            current.frameId = requestAnimationFrame(animate);
        }

        animate();
    }

    function playAudioAndAnimateLEDs(audioUrl, audioContextKey, button) {
        if (audioContexts[audioContextKey]) {
            audioContexts[audioContextKey].close();
        }
        audioContexts[audioContextKey] = new (window.AudioContext || window.webkitAudioContext)();
        setupAnalyser(audioContextKey);

        const audio = new Audio(audioUrl);
        audio.crossOrigin = "anonymous";
        const track = audioContexts[audioContextKey].createMediaElementSource(audio);
        track.connect(analysers[audioContextKey]);
        analysers[audioContextKey].connect(audioContexts[audioContextKey].destination);

        const playbackContext = audioContexts[audioContextKey];
        const finishPlayback = () => {
            if (audioContexts[audioContextKey] !== playbackContext) return;
            stopLEDAnimation(audioContextKey);
            if (button) {
                button.classList.remove('active');
                button.classList.add('inactive');
            }
        };
        audio.addEventListener('ended', finishPlayback, { once: true });
        audio.addEventListener('error', finishPlayback, { once: true });
        animateLEDs(audioContextKey);
        playEffectAudio(audio, finishPlayback);
    }

    // =========================================================================
    // ============ FUNCIÓN para enviar la pregunta al backend =================
    // =========================================================================
    // Para que el servidor genere la respuesta de Prex y devuelva audio_url
    async function sendQuestionToPrex(question) {
        playK1Sound();
        if (window.PrexRealtime?.speakLocally) {
            const response = await fetch('/api/lmstudio/chat', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({
                    text: question,
                    profile: window.PrexRealtime.localProfile || 'prex',
                    language: window.PrexRealtime.language || 'es',
                    history: [],
                }),
            });
            const data = await response.json().catch(() => ({}));
            if (!response.ok) throw new Error(data.error || 'No se ha podido responder');
            if (data.answer) await window.PrexRealtime.speakLocally(data.answer);
            return;
        }
        throw new Error('Voicebox Realtime no está disponible');
    }

    // =========================================================================
    // ======================= SUPER PURSUIT MODE ==============================
    // =========================================================================
    function renderCruiseMode() {
        const active = isSteeringAuto ? autoCruiseButton : isPursuitActive ? pursuitButton : normalCruiseButton;
        for (const button of [normalCruiseButton, autoCruiseButton, pursuitButton]) {
            const selected = button === active;
            button.classList.toggle('active', selected);
            button.classList.toggle('inactive', !selected);
        }
    }

    const LOCAL_STEERING_MAX_AGE_MS = 2000;
    let steeringExpiry;

    function showSteeringMode(active) {
        if (isSteeringAuto === active) return;
        isSteeringAuto = active;
        renderCruiseMode();
    }

    function updateLocalSteering(fields) {
        clearTimeout(steeringExpiry);
        const ageMs = fields?._steerAutoAgeMs;
        const active = fields?.steerAuto === true && Number.isFinite(ageMs) &&
            ageMs >= 0 && ageMs < LOCAL_STEERING_MAX_AGE_MS;
        showSteeringMode(active);
        if (active) {
            steeringExpiry = setTimeout(() => showSteeringMode(false), LOCAL_STEERING_MAX_AGE_MS - ageMs);
        }
    }

    function deactivatePursuit() {
        if (isPursuitActive) {
            console.log("🔴 Desactivando Pursuit Mode.");
            playAudio("FXSPMclose.mp3");
            isPursuitActive = false;
            renderCruiseMode();
        }
    }

    pursuitButton.addEventListener('click', () => {
        playK1Sound(); // Reproduce K1 al pulsar
        if (!isPursuitActive) {
            console.log("⚡ Activando Pursuit Mode...");
            playAudio("FXSPMopen.mp3");
            // Pursuit starts the turbine too: FUEL lights up and the turbine stays on after Pursuit ends. Pursuit is
            // the turbine even with the V8 chosen; over a running V8 it adds the turbine.
            if (!isPlayingTurbine) {
                fuelMode = 'turbina';
                startTurbine();
                fuelButton.classList.add('active');
                fuelButton.classList.remove('inactive');
            }
            else if (fuelMode === 'v8' && !turboLayer) { turboLayer = true; startTurbine(); }
            isPursuitActive = true;
            renderCruiseMode();
        }
    });

    normalCruiseButton.addEventListener('click', () => {
        playK1Sound();
        deactivatePursuit();
    });

    // AUTO displays actual steering state. ALT + AUTO is handled by realtime.js.
    autoCruiseButton.addEventListener('click', () => playK1Sound());

    // =========================================================================
    // ========= BOTONES DE PANEL IZQUIERDO/DERECHO (otros) ==================
    // =========================================================================
    const otherButtons = document.querySelectorAll('.panel.left .button, .panel.right .button');
    otherButtons.forEach(button => {
        // Excluir el botón "OIL PRESS" para que no se le asigne el comportamiento genérico
        button.addEventListener('click', () => {
            playK1Sound();
            // EGT is controlled exclusively by PREX Music. Do not toggle it
            // again here after the music player has set its real state.
            if (button.id === 'btn-oil-press' || button.id === 'btn-egt') return;
            if (button.classList.contains('active')) {
                button.classList.remove('active');
                button.classList.add('inactive');
            } else {
                button.classList.add('active');
                button.classList.remove('inactive');
            }
        });
    });


    // =========================================================================
    // ================= LÓGICA DE BOTONES: RADAR, OIL TEMP, FUEL ==============
    // =========================================================================
    radarButton.addEventListener('click', () => {
        playK1Sound();
        if (isPlayingScanner) {
            scanner.pause();
            scanner.currentTime = 0;
            if (audioContexts['scanner']) {
                audioContexts['scanner'].close();
            }
            isPlayingScanner = false;
        } else {
            if (audioContexts['scanner']) {
                audioContexts['scanner'].close();
            }
            audioContexts['scanner'] = new (window.AudioContext || window.webkitAudioContext)();
            setupAnalyser('scanner');

            scanner = new Audio('../audio/Scanner.wav');
            scanner.crossOrigin = "anonymous";
            scanner.loop = true;

            const track = audioContexts['scanner'].createMediaElementSource(scanner);
            track.connect(audioContexts['scanner'].destination);

            scanner.play();
            isPlayingScanner = true;
        }
    });

    oil1TempButton.addEventListener('click', () => {
        playK1Sound();
        if (audioContexts['oilTemp']) {
            audioContexts['oilTemp'].close();
        }
        audioContexts['oilTemp'] = new (window.AudioContext || window.webkitAudioContext)();
        setupAnalyser('oilTemp');

        const oil1MP3 = new Audio('../audio/output.mp3.wav');
        oil1MP3.crossOrigin = "anonymous";
        const track = audioContexts['oilTemp'].createMediaElementSource(oil1MP3);
        track.connect(analysers['oilTemp']);
        analysers['oilTemp'].connect(audioContexts['oilTemp'].destination);

        const playbackContext = audioContexts['oilTemp'];
        const finishPlayback = () => {
            if (audioContexts['oilTemp'] === playbackContext) stopLEDAnimation('oilTemp');
        };
        oil1MP3.addEventListener('ended', finishPlayback, { once: true });
        oil1MP3.addEventListener('error', finishPlayback, { once: true });
        animateLEDs('oilTemp');
        playEffectAudio(oil1MP3, finishPlayback);
    });

    fuelButton.addEventListener('click', () => {
        playK1Sound();
        if (isPlayingTurbine && fuelMode === 'v8') {
            stopV8();
            if (turboLayer) { turboLayer = false; try { turbine.pause(); audioContexts['turbine'].close(); } catch (_) {} }
            isPlayingTurbine = false;
        } else if (isPlayingTurbine) {
            turbine.pause();
            turbine.currentTime = 0;
            if (audioContexts['turbine']) {
                audioContexts['turbine'].close();
            }

            // Reproducir Turbine_off.mp3
            audioContexts['turbineOff'] = new (window.AudioContext || window.webkitAudioContext)();
            setupAnalyser('turbineOff');

            turbineOff = new Audio('../audio/Turbine_off.mp3');
            turbineOff.crossOrigin = "anonymous";
            const trackOff = audioContexts['turbineOff'].createMediaElementSource(turbineOff);
            trackOff.connect(audioContexts['turbineOff'].destination);

            turbineOff.play();
            isPlayingTurbine = false;
        } else {
            startFuel();
        }
    });

    // FUEL plays the chosen sound. The app sets window.prexFuelSound from its settings; a browser without the app
    // can use localStorage «prex_fuel_sound». «turbina» (default) or «v8». ALT + FUEL cycles the sounds here and
    // wins until the app's setting is changed again.
    const FUEL_SOUNDS = ['turbina', 'v8'];
    const FUEL_NAMES = { turbina: 'TURBINA', v8: 'V8 TRANS AM' };
    let fuelMode = 'turbina';
    let turboLayer = false;   // Pursuit's turbine over the V8
    function fuelChoice() {
        const ls = (k, v) => { try { if (v === undefined) return localStorage.getItem(k); if (v === null) localStorage.removeItem(k); else localStorage.setItem(k, v); } catch (_) {} return null; };
        const app = window.prexFuelSound;
        if (app && app !== ls('prex_fuel_app')) { ls('prex_fuel_app', app); ls('prex_fuel_sound', null); }
        const c = ls('prex_fuel_sound') || app;
        return FUEL_SOUNDS.includes(c) ? c : 'turbina';
    }
    window.PrexFuel = {
        // The next sound; if FUEL is on, it changes at once.
        next: () => {
            const next = FUEL_SOUNDS[(FUEL_SOUNDS.indexOf(fuelChoice()) + 1) % FUEL_SOUNDS.length];
            try { localStorage.setItem('prex_fuel_sound', next); } catch (_) {}
            if (isPlayingTurbine) {
                if (fuelMode === 'v8') stopV8(); else { try { turbine.pause(); audioContexts['turbine'].close(); } catch (_) {} }
                startFuel();
            }
            return FUEL_NAMES[next];
        },
    };
    function startFuel() {
        turboLayer = false;
        fuelMode = fuelChoice();
        if (fuelMode === 'v8') startV8(); else startTurbine();
    }

    // (the V8 and the turbine go in jumps): the ELM327 brings rpm only every few hundred ms, sometimes ~2 s.
    // Between two readings, carry on along the last slope (the car's speed changes smoothly), for at most two
    // usual intervals (1.5 s), so each new reading lands close to where the sound already is. Prediction, not
    // interpolation: it adds no delay. A new reading is a new rpm value (the app re-sends unchanged ones).
    const motorTrack = { v: null, t: 0, slope: 0, every: 500 };
    function motorNow() {
        const m = window.prexMotor;
        if (!m || m.rpm == null) return m;
        const k = motorTrack, now = Date.now();
        if (m.rpm !== k.v) {
            const dt = now - k.t;
            if (k.v != null && dt > 50 && dt < 3000) {
                k.every += (Math.min(2000, Math.max(100, dt)) - k.every) * 0.3;
                // At most ~30 km/h per second of change (2200 rpm/s): a misread cannot fling the sound.
                k.slope = Math.max(-2.2, Math.min(2.2, (m.rpm - k.v) / dt));
            } else k.slope = 0;
            k.v = m.rpm; k.t = now;
        }
        const ahead = Math.min(now - k.t, 2 * k.every, 1500);   // past the usual gap too, but not much: lifting off would overshoot
        let rpm = k.v + k.slope * ahead;
        rpm = k.v >= 0 ? Math.max(0, rpm) : Math.min(0, rpm);   // never predict through a stop into reverse
        return Object.assign({}, m, { rpm });
    }

    // The V8 (static/audio/v8-worklet.js): synthesised on the phone, fed 20 times a second with the motor's rpm
    // and power from window.prexMotor (the app's own OBD values, or the dashboard's when only the server has them).
    let v8 = null;
    async function startV8() {
        isPlayingTurbine = true;
        if (v8) { try { v8.ctx.close(); } catch (_) {} clearInterval(v8.feed); v8 = null; }
        const ctx = new (window.AudioContext || window.webkitAudioContext)();
        const gain = ctx.createGain();
        gain.gain.value = window.PrexVolumes ? window.PrexVolumes.get('turbine') : 1;
        gain.connect(ctx.destination);
        const me = { ctx, gain, node: null, feed: null, motor: null, proc: null };
        v8 = me;
        const send = m => { if (me.node) me.node.port.postMessage(m); else if (me.motor) (m.cmd === 'start' ? me.motor.start() : m.cmd === 'stop' ? me.motor.stop() : me.motor.set(m)); };
        try {
            await ctx.audioWorklet.addModule('/static/audio/v8-worklet.js?v=20261125taco');
            if (v8 !== me) return;
            me.node = new AudioWorkletNode(ctx, 'prex-v8', { outputChannelCount: [1] });
            me.node.connect(gain);
            // The dashboard's rpm arc becomes the V8's tachometer while it plays (kitt-paneles.js).
            me.node.port.onmessage = e => { if (v8 === me) window.prexV8 = Object.assign({ t: Date.now() }, e.data); };
        } catch (_) {
            // No AudioWorklet (old WebView, or not a secure page): the same synthesis on the main thread.
            if (typeof V8Motor === 'undefined') {
                await new Promise(ok => { const sc = document.createElement('script'); sc.src = '/static/audio/v8-worklet.js?v=20261125taco'; sc.onload = ok; sc.onerror = ok; document.head.appendChild(sc); });
            }
            if (v8 !== me) return;
            if (typeof V8Motor === 'undefined') {
                // It failed silently (wrong path). Never silence: the turbine instead.
                console.error('PREX: el V8 no se ha podido cargar; suena la turbina');
                v8 = null; try { ctx.close(); } catch (_) {}
                fuelMode = 'turbina';
                startTurbine();
                return;
            }
            me.motor = new V8Motor(ctx.sampleRate);
            me.proc = ctx.createScriptProcessor(1024, 0, 1);
            me.proc.onaudioprocess = e => { const o = e.outputBuffer.getChannelData(0); for (let i = 0; i < o.length; i += 128) me.motor.render(o.subarray(i, i + 128), Math.min(128, o.length - i));
                if (v8 === me) window.prexV8 = { rpm: Math.round(me.motor.rpm), gear: me.motor.gear, state: me.motor.state, t: Date.now() }; };
            me.proc.connect(gain);
        }
        ctx.resume().catch(() => {});
        send({ cmd: 'start' });
        me.feed = setInterval(() => {
            const m = motorNow();
            const live = m && m.rpm != null && Date.now() - m.t < 3000;
            send({ motorRpm: live ? m.rpm : 0, power: live && m.power != null ? m.power : 0,
                   pedal: live && m.pedal != null ? m.pedal : undefined, gear: live ? m.gear : undefined });
        }, 50);
    }
    function stopV8() {
        const me = v8;
        v8 = null;
        window.prexV8 = null;   // the arc goes back to the Tesla motor's rpm
        if (!me) return;
        if (me.node) me.node.port.postMessage({ cmd: 'stop' }); else if (me.motor) me.motor.stop();
        clearInterval(me.feed);
        setTimeout(() => { try { me.ctx.close(); } catch (_) {} }, 1800);   // let it wind down first
    }

    function startTurbine() {
        if (audioContexts['turbine']) {
            audioContexts['turbine'].close();
        }
        audioContexts['turbine'] = new (window.AudioContext || window.webkitAudioContext)();
        setupAnalyser('turbine');

        turbine = new Audio('../audio/Turbine.mp3');
        turbine.crossOrigin = "anonymous";
        turbine.loop = true;

        const track = audioContexts['turbine'].createMediaElementSource(turbine);
        // Its own level (ALT + MPI): a gain node, since the element's volume may not reach Web Audio.
        turbineGain = audioContexts['turbine'].createGain();
        turbineGain.gain.value = window.PrexVolumes ? window.PrexVolumes.get('turbine') : 1;
        // (the rpm change is subtle): a second gain follows the load, louder pulling, softer coasting.
        turbineLoad = audioContexts['turbine'].createGain();
        turbineLoad.gain.value = 0.8;
        track.connect(turbineLoad);
        turbineLoad.connect(turbineGain);
        turbineGain.connect(audioContexts['turbine'].destination);

        turbine.play().catch(() => {});
        isPlayingTurbine = true;
    }

    // The turbine follows the real motor. With live rpm from the dashboard (OBD or panda, fresher than 3 s) its pitch
    // rises from x0.85 standing to x1.45 at 12 000 rpm, smoothly; without data it plays as recorded. The app's OBD
    // values arrive here (LocalCarData.kt → window.prexLocal), dashboard panels on or off. The FUEL sound reads
    // window.prexMotor; the panels, when loaded, get the same values (prexLocalPanels). PrexPilot 2.18.1 sends the
    // adaptive cruise's real state every 0.5 s (accEstado, LocalCarData.feedAcc). The ACC button follows it, whoever
    // turned it on (button, double pull, voice or the P30's options): lit while active, blinking on «frena tú», dim if
    // only watching. The button is repainted with EVERY state (0.5 s), not only when it changes, so nothing else can
    // leave it off while the cruise is on; changes, and no state at all while the car data arrives, go to the server log
    // (Voicebox navegador: accion=acc) to check it on the next drive.
    let accShown = null, accSinEstadoDesde = 0, accSinEstadoDicho = false;
    function accReport(look, message) {
        try { window.PrexRealtime?.reportVoiceboxAction?.({ client_action: 'acc', action: look }, { ok: true, message }); } catch (_) {}
    }
    function updateAccButton(f) {
        if (!f) return;
        if (!Object.prototype.hasOwnProperty.call(f, "accEstado")) {
            if (f.speed == null && f.rpm == null) return;
            const t = Date.now();
            if (!accSinEstadoDesde) accSinEstadoDesde = t;
            if (!accSinEstadoDicho && t - accSinEstadoDesde > 15000) {
                accSinEstadoDicho = true;
                accReport("sin-estado", "llegan datos del coche pero ningún estado del adaptativo de PrexPilot en 15 s");
            }
            return;
        }
        accSinEstadoDesde = 0;
        const est = f.accEstado | 0, on = est > 0;
        const look = on ? (est === 6 ? "frena" : (f.accBloqueado || !f.accActua) ? "mira" : "on") : "off";
        if (look !== accShown) {
            accReport(look, `estado ${est}, actúa ${f.accActua ? 1 : 0}, bloqueado ${f.accBloqueado ? 1 : 0}, marcada ${f.accMarcada ?? "-"}`);
            accShown = look;
        }
        accButton.classList.toggle("active", on);
        accButton.classList.toggle("inactive", !on);
        accButton.classList.toggle("acc-frena", look === "frena");
        accButton.classList.toggle("acc-mira", look === "mira");
    }

    window.prexLocal = (f) => {
        updateLocalSteering(f);
        updateAccButton(f);
        const t = Date.now();
        if (f && f.rpm != null) window.prexMotor = { rpm: f.rpm, power: f.power, pedal: f.pedal, gear: f.gear, t };
        if (window.prexLocalPanels) window.prexLocalPanels(f);
        parking(f || {});
    };

    // (each profile in its own way, never the same phrase twice in a row). The panda's corner sensors (0x32E/0x33E
    // via PrexPilot → the app: parkFL, parkFR, parkRL, parkRR; 255 = nothing near, already null) decide it here, on
    // the phone: the clips were synthesised beforehand (server/tools/frases_aparcar.py) so they play at once,
    // coverage or busy GPU or not. «cerca»: a corner under 30 while the car moves, once per manoeuvre (again only
    // after all corners are clear, over 50, for 3 s). «susto»: it went under 20 and the car then got away (over 35)
    // while still moving: never just because the data stopped (car switched off next to the garage wall). Both only
    // while the gap is shrinking: leaving the garage in the morning (starting 15 cm from the wall, getting away) says
    // nothing. Units: cm (they match the distance covered at the car's own speed). In reverse the limit grows with
    // the speed (30 cm standing, up to 50 at ~1 km/h), and the clips lost their leading silence (up to 0.5 s). 20
    // recordings: 8 warnings instead of 5.
    const PARK_NEAR = 30, PARK_SCARE = 20, PARK_AWAY = 35, PARK_CLEAR = 50;
    const parkLimit = (f) => f.gear === 'R' ? Math.min(PARK_CLEAR, Math.max(PARK_NEAR, 15 + 33 * f.speed)) : PARK_NEAR;
    const parkState = { armed: true, scare: null, clearSince: 0, last: {}, phrases: null, prev: null, closing: false, active: 0 };
    fetch('/static/audio/aparcar/frases.json?v=20261125', { cache: 'no-cache' })
        .then(r => r.ok ? r.json() : null).then(j => { parkState.phrases = j; }).catch(() => {});
    function parkSay(moment, where) {
        const profile = (window.PrexRealtime && window.PrexRealtime.localProfile) || 'prex';
        const list = parkState.phrases && (parkState.phrases[profile] || parkState.phrases.prex);
        const options = list && list[moment];
        if (!options || !options.length) return;
        const key = profile + moment;
        let i = Math.floor(Math.random() * options.length);
        if (options.length > 1 && i === parkState.last[key]) i = (i + 1) % options.length;
        parkState.last[key] = i;
        const audio = new Audio('/static/audio/aparcar/' + options[i].audio + '?v=20261216');
        const duck = (on) => { try { window.PrexAndroid?.duckOthers?.(on); } catch (_) {} };
        duck(true);
        audio.onended = audio.onerror = () => duck(false);
        audio.play().catch(() => duck(false));
        try {
            window.PrexRealtime?.noteAnnouncement?.(options[i].texto, `tus sensores de aparcamiento: ${where}`);
            window.PrexRealtime?.reportVoiceboxAction?.({ client_action: 'aviso', action: 'aparcar' },
                { ok: true, message: `${moment} | ${options[i].texto}` });
        } catch (_) {}
    }
    function parking(f) {
        const front = f.parkFrontOn === true, rear = f.parkRearOn === true;
        const names = { parkFL: 'delantera izquierda', parkFR: 'delantera derecha', parkRL: 'trasera izquierda', parkRR: 'trasera derecha' };
        const active = [...(front ? ['parkFL', 'parkFR'] : []), ...(rear ? ['parkRL', 'parkRR'] : [])];
        const corners = active.filter(k => Number.isFinite(f[k]) && f[k] >= 0);
        const complete = active.length > 0 && active.every(k => corners.includes(k) || f[k] === null);
        if (!complete) {
            parkState.prev = null;
            parkState.closing = false;
            parkState.clearSince = 0;
            parkState.scare = null;
            return;
        }
        const activeMask = Number(front) + 2 * Number(rear);
        if (activeMask !== parkState.active) {
            parkState.active = activeMask;
            parkState.prev = null;
            parkState.closing = false;
            parkState.clearSince = 0;
        }
        if (!active.includes(parkState.scare)) parkState.scare = null;
        const near = Math.min(...corners.map(k => f[k]));
        const corner = corners.find(k => f[k] === near);
        if (corner) parkState.where = `esquina ${names[corner]} a ${near} cm`;
        const moving = typeof f.speed === 'number' && f.speed > 0.3 && f.gear !== 'P';
        const now = Date.now();
        // The sensors refresh ~4 times a second and the page gets ~20: compare with the last different value.
        if (near !== parkState.prev) {
            parkState.closing = parkState.prev !== null && near < parkState.prev;
            parkState.prev = near;
        }
        if (near < PARK_SCARE && moving && parkState.closing) parkState.scare = corner;
        if (parkState.armed && near < parkLimit(f) && moving && parkState.closing) {
            parkState.armed = false;
            parkSay('cerca', parkState.where + ', acercándose');
        } else if (parkState.scare && near > PARK_AWAY && moving) {
            parkState.scare = null;
            parkSay('susto', `una esquina llegó a menos de ${PARK_SCARE} cm del obstáculo y ya se ha alejado`);
        }
        if (near > PARK_CLEAR) {
            if (!parkState.clearSince) parkState.clearSince = now;
            if (now - parkState.clearSince > 3000) { parkState.armed = true; parkState.scare = null; }
        } else parkState.clearSince = 0;
    }
    window.prexParkingTest = (f) => parking(f);   // for checking from the console
    let turbineRate = 1;
    let turbineLoad = null;
    window.addEventListener('prex-volume', (e) => {
        if (e.detail.kind === 'turbine' && turbineGain) turbineGain.gain.value = e.detail.value;
        if (e.detail.kind === 'turbine' && v8) v8.gain.gain.value = e.detail.value;
    });
    setInterval(() => {
        if (!isPlayingTurbine || !turbine || (fuelMode !== 'turbina' && !turboLayer)) return;
        const m = motorNow();
        const live = m && m.rpm != null && Date.now() - m.t < 3000;
        // (too subtle): x0.7 standing to x1.75 at 12 000 rpm on a square-root curve, so the town range (0-5000
        // rpm) already sweeps x0.7-x1.4 instead of x0.85-x1.1.
        const target = live ? 0.7 + Math.sqrt(Math.min(Math.abs(m.rpm), 12000) / 12000) * 1.05 : 1;
        if (turbineLoad) {
            const kw = live && m.power != null ? m.power : 0;
            const load = live ? 0.65 + 0.35 * Math.min(1, Math.max(0, kw) / 120) : 0.8;
            turbineLoad.gain.value += (load - turbineLoad.gain.value) * 0.15;
        }
        // rpm comes from the app itself (window.prexLocal), so follow it closely: every 50 ms and ~0.2 s to
        // settle.
        turbineRate += (target - turbineRate) * 0.2;
        try { turbine.preservesPitch = false; turbine.playbackRate = Math.round(turbineRate * 100) / 100; } catch (_) {}
    }, 50);

    // API semántica para las órdenes de voz: evita que "apaga" convierta un
    // botón de alternancia en una activación accidental.
    window.PrexVehicleEffects = {
        // A button effect is animating the LEDs with its own sound (realtime.js then leaves them alone).
        ledsBusy: () => ledAnimationFrames.size > 0,
        activateTurbine: () => {
            if (!isPlayingTurbine) fuelButton.click();
            return { ok: true, message: "Turbina activada." };
        },
        deactivateTurbine: () => {
            if (!isPlayingTurbine) return { ok: true, message: "La turbina ya estaba desactivada." };
            fuelButton.click();
            return { ok: true, message: "Turbina desactivada." };
        },
        activateRadar: () => {
            if (!isPlayingScanner) radarButton.click();
            return { ok: true, message: "Radar activado." };
        },
        deactivateRadar: () => {
            if (!isPlayingScanner) return { ok: true, message: "El radar ya estaba desactivado." };
            radarButton.click();
            return { ok: true, message: "Radar desactivado." };
        },
        pressButton: (name) => {
            const buttons = {
                pursuit: 'btn-pursuit', normal_cruise: 'btn-normal-cruise',
                auto_cruise: 'btn-auto-cruise', radar: 'btn-radar',
                oil_temp: 'btn-oil-temp', oil_press: 'btn-oil-press',
                acc: 'btn-acc', egt: 'btn-egt', mpi: 'btn-mpi',
            };
            const button = document.getElementById(buttons[name]);
            if (!button) return { ok: false, message: "Botón del Voicebox no disponible." };
            if (name === 'auto_cruise') {
                if (isSteeringAuto) return { ok: true, message: "La dirección AUTO está activa." };
                // Como «prepara auto»: despierta a PrexPilot; enganchar sigue siendo el doble tirón.
                const bridge = window.PrexAndroid;
                const sent = bridge?.prexPilotPrepare ? bridge.prexPilotPrepare() : false;
                return sent
                    ? { ok: true, message: "Preparando el auto. Con los dos tonos, doble tirón." }
                    : { ok: false, message: "PrexPilot no responde. Usa el doble tirón." };
            }
            // Las órdenes verbales de activación deben ser idempotentes. Un
            // segundo "activa" no puede invertir un control que ya funciona.
            if (name === 'radar') return window.PrexVehicleEffects.activateRadar();
            if (name === 'oil_press') {
                if (document.fullscreenElement || document.webkitFullscreenElement || document.msFullscreenElement) {
                    return { ok: true, message: "La pantalla de OIL PRESS ya estaba activa." };
                }
            } else if ((name === 'pursuit' && isPursuitActive) || button.classList.contains('active')) {
                const names = {
                    oil_temp: 'OIL TEMP', acc: 'ACC', egt: 'EGT', mpi: 'MPI',
                };
                return { ok: true, message: `${names[name] || 'El control'} ya estaba activado.` };
            }
            button.click();
            if (name === 'acc' && !button.classList.contains('active')) {
                return { ok: false, message: "PrexPilot no responde: el crucero adaptativo sigue apagado." };
            }
            const names = {
                pursuit: 'Pursuit Mode', normal_cruise: 'Normal Cruise', auto_cruise: 'Auto Cruise',
                oil_temp: 'OIL TEMP', oil_press: 'OIL PRESS', acc: 'ACC', egt: 'EGT', mpi: 'MPI',
            };
            return { ok: true, message: `${names[name] || 'Control'} activado.` };
        },
    };

    // =========================================================================
    // ================== MPI BUTTON (MÚSICA) ==================================
    // =========================================================================
    // El manejador general ya ha cambiado el estado del botón; si ha quedado apagado, se para la música en vez de
    // volver a empezarla.
    const stopMpiMusic = () => {
        if (music) { music.pause(); music.currentTime = 0; music = null; }
        if (audioContexts['music']) { audioContexts['music'].close(); audioContexts['music'] = null; }
    };
    mpiButton.addEventListener('click', () => {
        if (!mpiButton.classList.contains('active')) { stopMpiMusic(); return; }
        playK1Sound();
        setTimeout(() => {
            if (!mpiButton.classList.contains('active')) return;   // apagado otra vez en ese medio segundo
            stopMpiMusic();
            audioContexts['music'] = new (window.AudioContext || window.webkitAudioContext)();
            setupAnalyser('music');

            music = new Audio('../audio/music.mp3');
            music.crossOrigin = "anonymous";

            const track = audioContexts['music'].createMediaElementSource(music);
            track.connect(audioContexts['music'].destination);

            music.play();

            music.addEventListener('ended', () => {
                mpiButton.classList.remove('active');
                mpiButton.classList.add('inactive');
            });
        }, 500);
    });

    // =========================================================================
    // ================= MP3 SELECT BUTTON (PARA ELEGIR ARCHIVO) ===============
    // =========================================================================
    selectMP3Button.addEventListener('click', () => {
        playK1Sound();
        audioFileInput.click();
    });

    let fileSelectionGeneration = 0;
    audioFileInput.addEventListener('change', function (event) {
        const selectionGeneration = ++fileSelectionGeneration;
        playK1Sound();
        const file = event.target.files[0];
        if (file) {
            const fileReader = new FileReader();
            fileReader.onload = function (e) {
                if (selectionGeneration !== fileSelectionGeneration) return;
                stopLEDAnimation('fileInput');
                if (audioContexts['fileInput']) {
                    audioContexts['fileInput'].close();
                }
                isMicrophone = false;
                audioContexts['fileInput'] = new (window.AudioContext || window.webkitAudioContext)();
                setupAnalyser('fileInput');

                const playbackContext = audioContexts['fileInput'];
                playbackContext.decodeAudioData(e.target.result, function (buffer) {
                    if (selectionGeneration !== fileSelectionGeneration || audioContexts['fileInput'] !== playbackContext) return;
                    if (sources['fileInput']) {
                        sources['fileInput'].disconnect();
                    }
                    sources['fileInput'] = audioContexts['fileInput'].createBufferSource();
                    sources['fileInput'].buffer = buffer;
                    sources['fileInput'].connect(analysers['fileInput']);
                    analysers['fileInput'].connect(audioContexts['fileInput'].destination);
                    sources['fileInput'].start(0);

                    animateLEDs('fileInput');
                    const playbackSource = sources['fileInput'];
                    playbackSource.addEventListener('ended', () => {
                        if (sources['fileInput'] === playbackSource) stopLEDAnimation('fileInput');
                    }, { once: true });
                }, () => {
                    if (audioContexts['fileInput'] === playbackContext) stopLEDAnimation('fileInput');
                });
            };
            fileReader.readAsArrayBuffer(file);
        }
    });

    // =========================================================================
    // ==================== VOICE RECOGNITION (MICRÓFONO) ======================
    // =========================================================================
    function startLegacyVoiceRecognition() {
        playK1Sound();
        try {
            const recognition = new (window.SpeechRecognition || window.webkitSpeechRecognition)();
            recognition.lang = 'es-ES';
            recognition.interimResults = false;
            recognition.maxAlternatives = 1;

            recognition.start();

            recognition.onresult = (event) => {
                const question = event.results[0][0].transcript;
                console.log('Pregunta detectada por micrófono:', question);
                // Llamamos a la función para enviar la pregunta al servidor y reproducir respuesta
                sendQuestionToPrex(question);
            };

            recognition.onerror = (event) => {
                console.error('❌ Error durante el reconocimiento de voz:', event.error);
                alert(`Error durante reconocimiento: ${event.error}`);
            };

            recognition.onend = () => {
                console.log('➡️ Servicio de reconocimiento desconectado');
            };
        } catch (error) {
            console.error('❌ Error al iniciar speech recognition:', error);
        }
    }

    useMicrophoneButton.addEventListener('click', async () => {
        playK1Sound();
        if (!window.PrexRealtime) {
            if (window.PREX_ENABLE_CLASSIC_FRONTEND === true) startLegacyVoiceRecognition();
            else alert('Voicebox Realtime no está disponible. Recarga la página.');
            return;
        }
        try {
            await window.PrexRealtime.toggle();
        } catch (error) {
            console.error('PREX Realtime no disponible:', error);
            alert(error.message || 'La voz no está disponible');
        }
    });

    // =========================================================================
    // ========= MOSTRAR/OCULTAR CONTROLES DE SENSIBILIDAD (ACC BUTTON) ========
    // =========================================================================
    accButton.addEventListener('click', () => {
        playK1Sound();
        // ACC = el crucero adaptativo de PrexPilot. El manejador general ya ha cambiado 'active'; aquí se le manda al
        // P30 lo que queda encendido. Sin puente o sin respuesta, el botón vuelve a como estaba.
        const accOn = accButton.classList.contains('active');
        const pilot = window.PrexAndroid;
        if (!pilot?.prexPilotCruise || !pilot.prexPilotCruise(accOn)) {
            accButton.classList.toggle('active', !accOn);
            accButton.classList.toggle('inactive', accOn);
            console.warn('ACC: PrexPilot no responde');
        }
        // La sensibilidad del micro ya no sale aquí: está con los volúmenes (ALT + SAT COMM).
    });

    // =========================================================================
    // ============ ESTABLECER MODO INICIAL (Normal Cruise por defecto) ========
    // =========================================================================
    renderCruiseMode();

    console.log('✅ Script combinado completado. Voicebox intacto, Pursuit Mode integrado.');
});

// =========================================================================
// ======= AJUSTE DINÁMICO PARA MÓVILES Y PC EN ORIENTACIÓN HORIZONTAL =====
// =========================================================================
function adjustScale() {
    const container = document.querySelector('.container');
    if (!container) return;

    // Reiniciamos cualquier transformación previa para medir la altura natural
    container.style.transform = 'none';

    // Mide la altura natural del contenedor (diseño original)
    const designHeight = container.offsetHeight;

    // Utilizamos un margen para dejar un pequeño espacio arriba y abajo (95% del alto disponible)
    const marginFactor = 0.80; //0.80 esta bien
    const safeHeight = window.innerHeight * marginFactor;

    // Calcula el factor de escala para que el contenedor se ajuste a safeHeight
    const scaleFactor = safeHeight / designHeight;

    // Si estamos en horizontal (ancho > alto) y el contenido es muy alto, se aplica la escala
    if (window.innerWidth > window.innerHeight && scaleFactor < 0.90) { // 0.90 bien
        container.style.transformOrigin = 'center center';
        container.style.transform = `scale(${scaleFactor})`;
    } else {
        container.style.transform = 'none';
    }
}

// Ejecuta el ajuste al cargar el DOM y al redimensionar la ventana
adjustScale();
window.addEventListener('resize', adjustScale);

console.log('✅ Ajuste de escala para horizontal completado.');

const oilPressButton = document.getElementById('btn-oil-press');
oilPressButton.addEventListener('click', () => {
    // playK1Sound(); // Reproduce el sonido característico
    console.log("oilPressButton pulsado");

    // Comprueba si ya estamos en pantalla completa
    if (
        !document.fullscreenElement &&
        !document.webkitFullscreenElement &&
        !document.msFullscreenElement
    ) {
        console.log("No estamos en fullscreen, intentando entrar...");
        const docEl = document.documentElement;
        if (docEl.requestFullscreen) {
            docEl.requestFullscreen()
                .then(() => console.log("Fullscreen activado (standard)."))
                .catch(err => console.error("Error en fullscreen:", err));
        } else if (docEl.webkitRequestFullscreen) {
            docEl.webkitRequestFullscreen();
            console.log("Fullscreen activado (webkit).");
        } else if (docEl.msRequestFullscreen) {
            docEl.msRequestFullscreen();
            console.log("Fullscreen activado (ms).");
        } else {
            console.log("La API de fullscreen no es soportada.");
        }
    } else {
        console.log("Saliendo de fullscreen...");
        if (document.exitFullscreen) {
            document.exitFullscreen()
                .then(() => console.log("Fullscreen desactivado (standard)."))
                .catch(err => console.error("Error al salir de fullscreen:", err));
        } else if (document.webkitExitFullscreen) {
            document.webkitExitFullscreen();
            console.log("Fullscreen desactivado (webkit).");
        } else if (document.msExitFullscreen) {
            document.msExitFullscreen();
            console.log("Fullscreen desactivado (ms).");
        }
    }
});

