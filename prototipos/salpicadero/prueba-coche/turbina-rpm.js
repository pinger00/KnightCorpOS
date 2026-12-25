// Turbine sound that follows the motor rpm: as the rpm rise the loop plays faster, so it sounds higher, and
// a little louder; regen brings the rpm and the turbine down. Turbine.mp3 lasts 30 min, so it stays a streamed
// <audio> (decoding it would take ~600 MB) and its playbackRate, with the pitch NOT preserved, does the work.
// The car sends rpm in steps (10 Hz on CAN, less over the network): the sound glides towards each new value
// instead of jumping.
//   PrexTurbina.start(url)  PrexTurbina.stop(offUrl)  PrexTurbina.setRpm(rpm)  PrexTurbina.state()
(function () {
    const MAX_RPM = 12000;            // The dashboard's scale (motor limit ~15 000; a normal trip peaks near 9 000)
    const RATE_IDLE = 0.8, RATE_MAX = 1.6;
    const GAIN_IDLE = 0.55, GAIN_MAX = 1.0;
    const GLIDE = 0.15;               // per 50 ms step: ~90 % of a change in 0.7 s

    let audio = null, ctx = null, gain = null, timer = null;
    let target = 0, current = 0;

    // A curve, not a straight line: in town (1 000-2 600 rpm) a linear scale barely moves the pitch (x0.85-0.97).
    // With ^0.6: 2 000 rpm x1.08, 4 500 (60 km/h) x1.24, 9 000 (120 km/h) x1.47.
    const share = rpm => Math.pow(Math.min(1, Math.max(0, rpm / MAX_RPM)), 0.6);
    const rateFor = rpm => RATE_IDLE + (RATE_MAX - RATE_IDLE) * share(rpm);
    const gainFor = rpm => GAIN_IDLE + (GAIN_MAX - GAIN_IDLE) * share(rpm);

    function tick() {
        current += (target - current) * GLIDE;
        if (Math.abs(target - current) < 5) current = target;
        audio.playbackRate = rateFor(current);
        gain.gain.value = gainFor(current);
    }

    window.PrexTurbina = {
        start(url) {
            if (audio) return;
            audio = new Audio(url);
            audio.loop = true;
            audio.preservesPitch = false;          // higher rpm = higher pitch, like a spinning turbine
            audio.playbackRate = rateFor(current);
            ctx = new (window.AudioContext || window.webkitAudioContext)();
            gain = ctx.createGain();
            gain.gain.value = gainFor(current);
            ctx.createMediaElementSource(audio).connect(gain);
            gain.connect(ctx.destination);
            // Chromium 156 rejects play() with a false AbortError while it plays: ignore it.
            audio.play().catch(() => {});
            timer = setInterval(tick, 50);
        },
        // offUrl: the spin-down (Turbine_off.mp3), as PREX's FUEL plays it; the driver missed it in the prototype.
        // The spin-down starts where the turbine was: same pitch (playbackRate) and volume as the loop at that
        // moment, not the fixed Turbine_off.mp3, which would jump to the x1.0 pitch.
        stop(offUrl) {
            if (!audio) return;
            const rate = audio.playbackRate, vol = gain.gain.value;
            clearInterval(timer); timer = null;
            audio.pause();
            ctx.close().catch(() => {});
            audio = ctx = gain = null;
            if (offUrl) {
                const off = new Audio(offUrl);
                off.preservesPitch = false;
                off.playbackRate = rate;
                off.volume = Math.min(1, vol);
                off.play().catch(() => {});
            }
        },
        setRpm(rpm) {
            target = Math.abs(Number(rpm) || 0);   // reverse sends negative rpm
        },
        state() {
            return audio ? { rpm: Math.round(current), rate: +audio.playbackRate.toFixed(2), gain: +gain.gain.value.toFixed(2) } : null;
        },
    };
})();
