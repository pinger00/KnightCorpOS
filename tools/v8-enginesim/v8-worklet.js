// V8 for the FUEL button. Synthesised, not recorded: no free multi-rpm V8 recordings exist, and a synthesis follows the
// motor continuously at any rpm.
//
// A 5.0 L cross-plane V8 like KITT's 1982 Trans Am: firing order 1-8-4-3-6-5-7-2, odd cylinders on the left bank.
// Every 90° of crank a cylinder fires, but each bank gets its pulses unevenly (L R R L R L L R): that uneven
// spacing in each exhaust is the V8 burble. Each pulse goes down its bank's pipe (a comb filter: pipe
// reflections), both banks meet, then the muffler (low-pass, brighter under load) and the body resonance.
// Intake roar grows with load; lifting off gives overrun pops.
//
// The Tesla has one gear, so the engine speed comes from a virtual gearbox. The Trans Am's 5-speed manual, Borg-Warner T-5
// (2.95/1.94/1.34/1.00/0.73) with the short 3.73 axle and a 2.05 m tyre; it was a 4-speed automatic (700R4) on 3.23, whose
// 3rd ran to ~180 km/h. Engine speed comes from the car's speed (motor rpm / 74.6 = km/h, checked on the reference car) and
// the power asked for (kW): it shifts up later the harder you accelerate, drops a gear to pull, slips the clutch when
// pulling away. Inputs come from the page 20 times a second: {motorRpm, power, pedal, gear}. In P or N it revs freely with
// the accelerator, up to the limiter.
//
// One file for the browser (AudioWorkletProcessor) and for Node (tools render a demo with the same code).

const IDLE = 880;
const REDLINE = 5200;              // the 305's limiter (rpm)                 // warm idle rpm (the Z28 recording idles at ~900)

// Sound parameters, fitted to the 1982 Z28 recording (tools/v8_ajuste.py). Kept apart so they can be tuned.
const V8_TUNE = { bankR: 0.773, hpHz: 58.9, bodyHz: 104.3, bodyQ: 1.73, bodyGain: 1.0, lpGain: 0.15, fb: 0.249, pulseIdleMs: 7.28, roughIdle: 0.484, outGain: 2.6 };

// The bank contains cycle-aligned Engine Sim audio from one V8.
// Load and coast use the same phase clock and share the gain of the original simulation.
class EngineSimSamples {
  constructor(buffer, outputRate) {
    const view = new DataView(buffer);
    // ESV8: 2 states per step (coast, full). ESV9: 3 states (coast 0.012, light 0.075, full 1.0).
    const sig = view.getUint32(0, true);
    if (sig !== 0x38565345 && sig !== 0x39565345) throw new Error("Invalid Engine Sim bank signature");
    this.rate = view.getUint16(4, true);
    this.cycles = view.getUint16(6, true);
    const count = view.getUint16(8, true);
    this.states = sig === 0x39565345 ? view.getUint16(10, true) : 2;
    if (this.rate !== 24000 || (this.cycles !== 8 && this.cycles !== 64) || count < 2 || count > 32 || this.states < 2 || this.states > 3) throw new Error("Invalid Engine Sim bank header");
    let offset = sig === 0x39565345 ? 12 : 10;
    this.rpms = [];
    for (let i = 0; i < count; i++) {
      const rpm = view.getUint16(offset, true);
      if (rpm < 500 || rpm > 7000 || (i && rpm <= this.rpms[i - 1])) throw new Error("Invalid F4 RPM steps");
      this.rpms.push(rpm);
      offset += 2;
    }
    const chunks = [];
    for (let i = 0; i < 2 + count * this.states; i++) {
      const frames = view.getUint32(offset, true);
      offset += 4;
      if (frames < 2 || frames > 12 * this.rate || offset + frames * 2 > view.byteLength) throw new Error("Invalid F4 sample length");
      const chunk = new Float32Array(frames);
      for (let j = 0; j < frames; j++) chunk[j] = view.getInt16(offset + 2 * j, true) / 32768;
      chunks.push(chunk);
      offset += frames * 2;
    }
    if (offset !== view.byteLength) throw new Error("Invalid trailing F4 data");
    [this.ignition, this.shutdown] = chunks;
    this.loops = chunks.slice(2);
    this.outputRate = outputRate;
    this.reset();
    this.over = 0;
  }

  reset() {
    this.phase = 0;
    this.age = 0;
    this.load = 0;
    this.lastRpm = 0;
    this.lastLevel = 0;
    this.spark = 1;
  }

  static read(chunk, index) {
    const frame = Math.floor(index);
    const next = frame + 1 < chunk.length ? frame + 1 : 0;
    return chunk[frame] + (chunk[next] - chunk[frame]) * (index - frame);
  }

  static fade(x) {
    const v = Math.max(0, Math.min(1, x));
    return v * v * (3 - 2 * v);
  }

  render(out, n, motor) {
    const rate = this.outputRate;
    const rpm = Math.max(0, motor.rpm);
    const lastRpm = this.lastRpm;
    const desiredLoad = Math.max(0, Math.min(1, motor.overrun && this.states !== 3 ? motor.load * 0.28 : motor.load));
    const overSmooth = 1 - Math.exp(-1 / (rate * 0.15));
    const previousLoad = this.load;
    this.load += (desiredLoad - this.load) * (1 - Math.exp(-n / (rate * 0.090)));
    let lo = 0;
    while (lo < this.rpms.length - 2 && lastRpm > this.rpms[lo + 1]) lo++;
    const lastLevel = this.lastLevel;
    const stopping = motor.state === "stopping";
    const tau = 1 / rate;
    const sparkSmooth = 1 - Math.exp(-tau / 0.009);
    for (let i = 0; i < n; i++) {
      const progress = (i + 1) / n;
      const load = Math.pow(previousLoad + (this.load - previousLoad) * progress, 1.65);
      const instantRpm = lastRpm + (rpm - lastRpm) * progress;
      while (lo < this.rpms.length - 2 && instantRpm > this.rpms[lo + 1]) lo++;
      while (lo > 0 && instantRpm < this.rpms[lo]) lo--;
      const hi = lo + 1;
      const band = Math.max(0, Math.min(1,
          (instantRpm - this.rpms[lo]) / (this.rpms[hi] - this.rpms[lo])));
      const S = this.states, rd = (k, j) => { const c = this.loops[S * k + j]; return EngineSimSamples.read(c, this.phase * c.length); };
      let lc, hc;
      if (S === 3) {
        // Light throttle (idle, cruise) to full with the load; overrun fades to the coast take.
        this.over += ((motor.overrun ? 1 : 0) - this.over) * overSmooth;
        const ov = this.over;
        lc = (rd(lo, 1) * (1 - load) + rd(lo, 2) * load) * (1 - ov) + rd(lo, 0) * ov;
        hc = (rd(hi, 1) * (1 - load) + rd(hi, 2) * load) * (1 - ov) + rd(hi, 0) * ov;
      } else {
        lc = rd(lo, 0) * (1 - load) + rd(lo, 1) * load;
        hc = rd(hi, 0) * (1 - load) + rd(hi, 1) * load;
      }
      let sample = (lc * (1 - band) + hc * band) * (lastLevel + (motor.level - lastLevel) * progress);
      const desiredSpark = motor.cut ? 0.12 : 1;
      this.spark += (desiredSpark - this.spark) * sparkSmooth;
      sample *= this.spark;
      if (this.age < 1.16) {
        const blend = EngineSimSamples.fade((this.age - 0.54) / 0.56);
        const j = this.age * this.rate;
        const crank = j < this.ignition.length ? EngineSimSamples.read(this.ignition, j) : 0;
        sample = sample * blend + crank * (1 - blend);
      }
      if (stopping) {
        const t = Math.max(0, motor.stateT - (n - i) * tau);
        const blend = EngineSimSamples.fade(t / 0.24);
        const j = t * this.rate;
        const tail = j < this.shutdown.length ? EngineSimSamples.read(this.shutdown, j) : 0;
        sample = sample * (1 - blend) + tail * blend * (1 - EngineSimSamples.fade((t - 1.1) / 0.27));
      }
      out[i] = sample;
      this.phase += instantRpm * tau / (120 * this.cycles);
      this.phase -= Math.floor(this.phase);
      this.age += tau;
    }
    this.lastRpm = rpm;
    this.lastLevel = motor.level;
  }
}

class V8Motor {
  constructor(fs, tune) {
    this.fs = fs;
    this.tune = Object.assign({}, V8_TUNE, tune || {});
    this.theta = 0;               // crank angle, degrees, 0..720
    this.rpm = 0;                 // engine rpm actually turning
    this.load = 0;                // 0..1, smoothed
    this.gear = 1;
    this.sinceShift = 9;          // seconds since the last shift
    this.lastShift = 0;           // +1 up, -1 down
    this.loadHeld = 0;            // load held over the last seconds (falls slowly)
    this.kickT = 0;               // how long the pedal has been asking for a kick-down
    this.state = "off";           // off, cranking, running, stopping
    this.free = false;            // in P/N: revs with the pedal
    this.cut = false;             // rev limiter cutting the ignition
    this.stateT = 0;
    this.input = { motorRpm: 0, power: 0 };
    this.level = 0;               // master level (fades on start/stop)
    this.nextFire = 0;
    // Firing: one every 90°. Bank of each, and a fixed per-cylinder strength (no two cylinders are identical).
    this.banks = [0, 1, 1, 0, 1, 0, 0, 1];
    // Compared with a real 1982 Z28 (same 305 V8): fixed differences between cylinders must be small (they make a
    // 7-30 Hz rumble the real one has not); the life is in the random cycle-to-cycle variation instead.
    this.cylAmp = [1.0, 0.98, 1.02, 0.99, 1.01, 0.985, 1.025, 0.995];
    this.wander = 0;              // idle speed wanders a little, as a real carburetted V8
    this.env = [0, 0];            // pulse envelope per bank
    this.envNoise = [0, 0];
    // Pipe reflections per bank: different lengths (6.1 / 6.9 ms) make the two banks beat against each other.
    this.pipeLen = [Math.round(0.0061 * fs), Math.round(0.0069 * fs)];
    this.pipe = [new Float32Array(this.pipeLen[0] + 1), new Float32Array(this.pipeLen[1] + 1)];
    this.pipeIdx = [0, 0];
    // Filters' state.
    this.lp1 = 0; this.lp2 = 0; this.hX1 = 0; this.hX2 = 0; this.hY1 = 0; this.hY2 = 0;
    this.bpX1 = 0; this.bpX2 = 0; this.bpZ1 = 0; this.bpZ2 = 0;   // body resonance (biquad band-pass)
    this.inX1 = 0; this.inX2 = 0; this.inZ1 = 0; this.inZ2 = 0;   // intake band-pass
    this.pop = 0;                          // overrun crack envelope
    this.prevSpeed = 0;
    this.seed = 22695477;
    this.starter = 0;
  }

  rnd() {                                   // fast deterministic noise, -1..1
    this.seed = (Math.imul(this.seed, 1664525) + 1013904223) | 0;
    return this.seed / 2147483648;
  }

  set(input) { Object.assign(this.input, input); }

  setSampleBank(buffer) {
    this.engineSimSamples = new EngineSimSamples(buffer, this.fs);
  }

  start() {
    if (this.state === "off" || this.state === "stopping") {
      this.state = "cranking";
      this.stateT = 0;
      if (this.engineSimSamples) this.engineSimSamples.reset();
    }
  }
  stop() { if (this.state !== "off") { this.state = "stopping"; this.stateT = 0; } }

  // Engine rpm the gearbox asks for, once per block (128 samples), from car speed and load.
  target(dt) {
    const kmh = Math.abs(this.input.motorRpm || 0) / 74.6;
    const v = kmh / 3.6;
    const ratios = [2.95, 1.94, 1.34, 1.0, 0.73];   // full throttle shifts ~52 / 80 / 116 / 155 km/h
    const wheelRpm = v / 2.05 * 60 * 3.73;
    const p = this.input.power || 0;
    const pedal = this.input.pedal;           // accelerator % (OBD DI_pedalPos), or undefined without it
    const gear = this.input.gear;             // "P", "R", "N", "D" (OBD), or undefined
    // Load: the accelerator when we have it (it answers at once, as a real throttle); otherwise from power:
    // 10 kW ≈ 0.12, 20 kW ≈ 0.2, 120 kW ≈ 0.7, 200 kW and more = 1 (cruising is light).
    const fromPower = p > 0 ? Math.min(1, Math.pow(p / 200, 0.7)) : 0;
    const want = pedal != null ? Math.min(1, Math.max(Math.pow(pedal / 100, 1.1), fromPower * 0.8)) : fromPower;
    this.load += (want - this.load) * Math.min(1, dt * (pedal != null ? 14 : 8));
    const L = this.load;
    // Drives like someone with a manual box: it holds the gear, shifts up only if the next gear will not be
    // lugging, and does not undo a shift for 3 s unless the engine would stall. The up-shift point follows the load
    // held over the last seconds (lifting for a moment does not shift up); a kick-down needs the pedal down for a
    // moment, not a blip.
    this.sinceShift += dt;
    this.loadHeld = L > this.loadHeld ? L : this.loadHeld + (L - this.loadHeld) * Math.min(1, dt / 2.5);
    this.kickT = L > 0.5 ? this.kickT + dt : 0;
    const inGear = g => wheelRpm * ratios[g - 1];
    // Below this it labours. 2nd pulls from walking pace (~14 km/h); 1st is only to pull away or nearly stopped.
    const lug = g => g === 2 ? (kmh < 9 ? 1100 : 800) : 1100;
    const upAt = 1500 + 3200 * Math.max(L, this.loadHeld);  // light throttle ~1600-1900, full throttle ~4700
    const settled = s => this.sinceShift > (this.lastShift === s ? 1.2 : 4);   // undoing a shift waits 4 s
    const shift = d => { this.gear += d; this.lastShift = d; this.sinceShift = 0; };
    if (this.gear > 1 && inGear(this.gear) < lug(this.gear) - (this.sinceShift < 3 ? 250 : 0) && this.sinceShift > 0.8) shift(-1);   // labouring
    else if (this.gear < ratios.length && inGear(this.gear) > upAt && inGear(this.gear + 1) > lug(this.gear + 1) + 150 && settled(1)) shift(1);
    else if (this.gear > 1 && this.kickT > 0.3 && inGear(this.gear) < 1500 + 2200 * L
             && inGear(this.gear - 1) < Math.min(4600, upAt - 700) && settled(-1)) shift(-1);   // kick-down to pull
    // Clutch: pulling away in 1st it slips, the engine above the wheels (~2300 rpm at full load), as before with the converter.
    const stall = IDLE + 1500 * L;
    const coupled = inGear(this.gear);
    const slip = kmh < 25 && this.gear === 1 ? Math.max(0, stall - coupled) * Math.max(0, 1 - kmh / 25) : 0;
    let t = Math.max(IDLE, coupled + slip);
    if (kmh < 2) t = IDLE + 1600 * L * 0.9;
    // In P or N the engine is free: it revs with the pedal up to the limiter, and drops back when released.
    this.free = (gear === "P" || gear === "N") && kmh < 5 && pedal != null;
    if (this.free) t = IDLE + Math.pow(Math.min(1, pedal / 100), 0.9) * (REDLINE + 150 - IDLE);
    // Overrun: speed falling with no power.
    const decel = kmh < this.prevSpeed - 0.02;
    this.overrun = p < 2 && decel && t > 1300;
    this.prevSpeed = kmh;
    this.wander += (this.rnd() * 60 - this.wander) * Math.min(1, dt * 1.5);
    if (t < IDLE + 200) t += this.wander;
    return Math.min(t, REDLINE + 150);
  }

  // Fill out[] with n samples.
  render(out, n) {
    const fs = this.fs, dt = n / fs;
    this.stateT += dt;
    let tgt = 0;
    if (this.state === "cranking") {
      // Starter: ~0.7 s turning slowly, then it catches and flares before settling. Against the real 1982 Z28 start
      // (Freesound 16692): it cranks ~0.6 s at ~12 compressions a second (~180 rpm), catches at ~1050 rpm without
      // flaring, stumbles once and settles (that one is a cold start, so its fast idle stays at 1100; this is a
      // warm car and settles to idle). It was 0.75 s and a flare to 1500.
      if (this.stateT < 0.6) { tgt = 245; this.starter = 1; this.levelTarget = 0.8; }
      else { this.state = "running"; this.stateT = 0; this.starter = 0; this.rpm = 1050; }
    }
    if (this.state === "running") {
      tgt = this.target(dt);
      if (this.stateT < 2.5) tgt = Math.max(tgt, IDLE + 180 * (1 - this.stateT / 2.5) - 140 * Math.exp(-Math.pow((this.stateT - 0.6) / 0.18, 2)));
      this.levelTarget = 1;
    }
    if (this.state === "stopping") {
      tgt = 0; this.levelTarget = 0;
      if (this.stateT > 1.4) { this.state = "off"; }
    }
    if (this.state === "off") { out.fill(0); this.rpm = 0; this.level = 0; return; }
    // Engine inertia: rises up to 7000 rpm/s, falls up to 3500 rpm/s (a shift drops ~1500 rpm in ~0.4 s).
    // Free in neutral it is quicker: 13000 up, 4500 down.
    const up = (this.free ? 13000 : 7000) * dt, down = (this.state === "stopping" ? 1800 : this.free ? 4500 : 3500) * dt;
    // Rev limiter: past the red line the ignition is cut, the engine only falls, until it is 250 rpm under it,
    // then it fires and climbs again (the bounce).
    if (this.rpm > REDLINE) this.cut = true;
    else if (this.rpm < REDLINE - 250) this.cut = false;
    if (this.cut) this.rpm -= 6000 * dt;
    else this.rpm += Math.max(-down, Math.min(up, tgt - this.rpm));
    this.level += ((this.levelTarget ?? 1) - this.level) * Math.min(1, dt * (this.state === "stopping" ? 2.5 : 6));

    if (this.engineSimSamples) { this.engineSimSamples.render(out, n, this); return; }

    const rpm = Math.max(0, this.rpm), load = this.load, rn = Math.min(1, rpm / 5600);
    const dTheta = rpm / 60 * 360 / fs;
    const T = this.tune;
    const decay = Math.exp(-1 / (fs * (0.0016 + T.pulseIdleMs / 1000 * (1 - rn))));   // pulse: 1.6 ms at the top, longer at idle
    const pulseAmp = (this.state === "cranking" ? 3 : 0.45 + 0.55 * load) * (this.overrun ? 0.55 : 1);
    const fb = T.fb;                                         // pipe reflection (0.62 droned at ~160 Hz)
    // Cranking (no combustion yet): only the deep thumps of the compressions get out (real Z28: 98 % under 100 Hz).
    const cutoff = this.starter ? 75 : 230 + 1900 * load + 1000 * rn;                          // muffler: the Z28 idles dark (little above 250 Hz)
    const a = Math.exp(-2 * Math.PI * cutoff / fs);
    // Body resonance ~ 95 Hz (biquad band-pass, RBJ), intake ~ 900 Hz.
    const bq = (f, q) => { const w = 2 * Math.PI * f / fs, al = Math.sin(w) / (2 * q), a0 = 1 + al;
      return [al / a0, -al / a0, -2 * Math.cos(w) / a0, (1 - al) / a0]; };
    const [b0, , a1, a2] = bq(T.bodyHz, T.bodyQ);
    // High-pass (RBJ biquad): the deep rumble under the firing.
    const hw = 2 * Math.PI * T.hpHz / fs, hal = Math.sin(hw) / (2 * 0.707), ha0 = 1 + hal, hc = Math.cos(hw);
    const hb0 = (1 + hc) / 2 / ha0, hb1 = -(1 + hc) / ha0, ha1 = -2 * hc / ha0, ha2 = (1 - hal) / ha0;
    const [ib0, , ia1, ia2] = bq(650 + 900 * rn, 1.4);
    const intakeGain = 0.025 + 0.04 * load * (0.4 + rn);
    // Random spacing and strength of the firings smear every harmonic into noise. A real V8 is lumpy at idle and
    // fires evenly once it revs: the randomness stays at idle and fades out over the first 700 rpm above it. The
    // spark is locked to the crank, so the firing instant hardly wanders (only a trace is left); the lumpy idle
    // comes from cycle-to-cycle strength.
    const smooth = Math.max(0, 1 - (rpm - IDLE) / 700);
    const timingJitter = 0.001;
    const ampJitter = T.roughIdle * (1 - 0.55 * load) * (0.1 + 0.9 * smooth);

    for (let i = 0; i < n; i++) {
      // Cranking: the crank slows on every compression (4 a turn), the «rru-rru-rru» of a starter.
      const crank = this.starter ? 1 - 0.45 * Math.pow(Math.sin(Math.PI * (this.theta % 90) / 90), 2) : 1;
      this.theta += dTheta * crank;
      if (this.theta >= 720) { this.theta -= 720; this.nextFire -= 720; }
      while (rpm > 30 && this.nextFire <= this.theta) {
        if (this.cut) { this.nextFire += 90; continue; }   // limiter: no spark
        const k = ((Math.round(this.nextFire / 90) % 8) + 8) % 8;
        const bank = this.banks[k];
        const jitter = 1 + ampJitter * this.rnd();   // the Z28 idles rough; revving and under load it evens out
        this.env[bank] += pulseAmp * this.cylAmp[k] * jitter;
        this.envNoise[bank] = 0.01;
        // Overrun: now and then unburnt fuel cracks in the exhaust.
        if (this.overrun && this.rnd() > 0.93) this.pop = 1.4 + 0.6 * this.rnd();
        this.nextFire += 90 * (1 + timingJitter * this.rnd());
      }
      let mix = 0;
      for (let b = 0; b < 2; b++) {
        const x = this.env[b] * (1 - this.envNoise[b] + this.envNoise[b] * this.rnd());
        this.env[b] *= decay;
        const P = this.pipe[b], len = this.pipeLen[b];
        let j = this.pipeIdx[b];
        const y = x + fb * P[j];
        P[j] = y;
        this.pipeIdx[b] = (j + 1) % len;
        mix += y * (b === 0 ? 1 : T.bankR);
      }
      if (this.pop > 0.001) { mix += this.pop * this.rnd(); this.pop *= 0.9965; }
      // Muffler: two one-pole low-passes.
      this.lp1 = (1 - a) * mix + a * this.lp1;
      this.lp2 = (1 - a) * this.lp1 + a * this.lp2;
      // Body resonance (direct form I band-pass: b1 = 0, b2 = -b0).
      const x0 = this.lp2;
      const body = b0 * x0 - b0 * this.bpX2 - a1 * this.bpZ1 - a2 * this.bpZ2;
      this.bpX2 = this.bpX1; this.bpX1 = x0; this.bpZ2 = this.bpZ1; this.bpZ1 = body;
      const bodyOut = this.starter ? 0.03 * body : body;
      // Intake: band-passed noise breathing with the firing.
      const nz = this.rnd() * (this.env[0] + this.env[1]) * 1.5;
      const inta = ib0 * nz - ib0 * this.inX2 - ia1 * this.inZ1 - ia2 * this.inZ2;
      this.inX2 = this.inX1; this.inX1 = nz; this.inZ2 = this.inZ1; this.inZ1 = inta;
      // Starter: the solenoid's clack, then the pinion's gear whine with its harmonics, its pitch and strength
      // falling on every compression with the crank, plus a little mechanical rattle.
      let st = 0;
      if (this.starter) {
        this.stPh = (this.stPh || 0) + 2 * Math.PI * 290 * crank / fs;
        const w = Math.sin(this.stPh) + 0.6 * Math.sin(2 * this.stPh + 0.4) + 0.35 * Math.sin(3 * this.stPh + 1.1) + 0.2 * Math.sin(5 * this.stPh);
        st = 0.001 * w * (0.45 + 0.55 * crank) + 0.0006 * this.rnd() * crank;   // the real one: 98 % deep thumps, hardly any whine
        const tc = this.stateT - dt + i / fs;                 // time since the key was turned
        if (tc < 0.04) st += 0.5 * this.rnd() * Math.exp(-tc / 0.006);   // solenoid clack
      }
      const s = T.lpGain * this.lp2 + T.bodyGain * bodyOut + intakeGain * inta + st;
      // High-pass, then a soft clip for grit.
      const hp = hb0 * s + hb1 * this.hX1 + hb0 * this.hX2 - ha1 * this.hY1 - ha2 * this.hY2;
      this.hX2 = this.hX1; this.hX1 = s; this.hY2 = this.hY1; this.hY1 = hp;
      out[i] = Math.tanh(1.4 * T.outGain * hp) * 0.75 * this.level;
    }
  }
}

if (typeof registerProcessor === "function") {
  registerProcessor("prex-v8", class extends AudioWorkletProcessor {
    constructor() {
      super();
      this.motor = new V8Motor(sampleRate);
      this.port.onmessage = e => {
        const m = e.data || {};
        if (m.cmd === "bank") {
          try { this.motor.setSampleBank(m.bank); } catch (_) { this.port.postMessage({ audioFallback: true }); }
        } else if (m.cmd === "start") this.motor.start();
        else if (m.cmd === "stop") this.motor.stop();
        else this.motor.set(m);
      };
    }
    process(_, outputs) {
      const out = outputs[0];
      this.motor.render(out[0], out[0].length);
      // The page's tachometer follows the V8 itself (rpm and gear), ~20 times a second.
      if ((this.n = (this.n || 0) + out[0].length) >= sampleRate / 20) {
        this.n = 0;
        this.port.postMessage({ rpm: Math.round(this.motor.rpm), gear: this.motor.gear, state: this.motor.state });
      }
      for (let c = 1; c < out.length; c++) out[c].set(out[0]);
      return true;
    }
  });
}
if (typeof module !== "undefined") module.exports = { V8Motor, V8_TUNE };
