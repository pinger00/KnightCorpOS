// Renders the FUEL V8 (app/static/audio/v8-worklet.js, the same code the voicebox runs) to a WAV, driving it like
// the app would: motor rpm (km/h x 74.6) and power (kW) 20 times a second.
//   node tools/v8_demo.cjs salida.wav [guion.json]   (guion: [[t_s, kmh, kW, pedal%?, gear?], ...], linear in between)
const fs = require("node:fs");
const path = require("node:path");
const { V8Motor } = require(path.join(__dirname, "..", "app", "static", "audio", "v8-worklet.js"));

const FS = 48000;
const script = process.argv[3] ? JSON.parse(fs.readFileSync(process.argv[3], "utf8")) : [
  [0, 0, 0], [4, 0, 0],                       // start and idle
  [4.2, 0, 250], [8, 55, 240], [13, 110, 170], // full throttle 0-110
  [13.3, 110, 22], [17, 112, 20],             // cruise
  [17.2, 112, -25], [22, 65, -30],            // lift off: overrun
  [22.3, 65, 90], [26, 92, 80],               // overtake
  [26.3, 92, -35], [33, 3, -20], [34, 0, 0], [37, 0, 0], // brake to a stop, idle
];
const at = t => {
  let i = 0;
  while (i < script.length - 1 && script[i + 1][0] <= t) i++;
  const a = script[i], b = script[Math.min(i + 1, script.length - 1)];
  const f = b[0] > a[0] ? Math.min(1, Math.max(0, (t - a[0]) / (b[0] - a[0]))) : 0;
  // Optional 4th and 5th columns: accelerator % and gear ("P", "N", "D"), as the OBD gives them.
  const ped = a[3] == null ? undefined : a[3] + ((b[3] ?? a[3]) - a[3]) * f;
  return [a[1] + (b[1] - a[1]) * f, a[2] + (b[2] - a[2]) * f, ped, a[4]];
};
const end = script[script.length - 1][0] + 2;
const m = new V8Motor(FS, process.env.V8_TUNE ? JSON.parse(process.env.V8_TUNE) : undefined);
m.start();
const total = Math.round(end * FS), out = new Float32Array(total), block = new Float32Array(128);
let stopped = false, peak = 0, sum = 0, gears = [];
for (let n = 0; n < total; n += 128) {
  const t = n / FS;
  if (n % Math.round(FS / 20) < 128) { const [kmh, kw, pedal, gear] = at(t); m.set({ motorRpm: kmh * 74.6, power: kw, pedal, gear }); }
  if (!stopped && t > end - 1.6) { m.stop(); stopped = true; }
  m.render(block, 128);
  for (let i = 0; i < 128 && n + i < total; i++) { const v = block[i]; out[n + i] = v; peak = Math.max(peak, Math.abs(v)); sum += v * v; if (!Number.isFinite(v)) throw new Error("NaN at " + t); }
  if (n % FS < 128) gears.push(`${t.toFixed(0)}s:${m.gear}a/${Math.round(m.rpm)}`);
}
const buf = Buffer.alloc(44 + total * 2);
buf.write("RIFF", 0); buf.writeUInt32LE(36 + total * 2, 4); buf.write("WAVE", 8); buf.write("fmt ", 12);
buf.writeUInt32LE(16, 16); buf.writeUInt16LE(1, 20); buf.writeUInt16LE(1, 22); buf.writeUInt32LE(FS, 24);
buf.writeUInt32LE(FS * 2, 28); buf.writeUInt16LE(2, 32); buf.writeUInt16LE(16, 34); buf.write("data", 36); buf.writeUInt32LE(total * 2, 40);
for (let i = 0; i < total; i++) buf.writeInt16LE(Math.round(Math.max(-1, Math.min(1, out[i])) * 32767), 44 + i * 2);
fs.writeFileSync(process.argv[2] || "v8-demo.wav", buf);
console.log(JSON.stringify({ seconds: end, peak: +peak.toFixed(3), rms: +Math.sqrt(sum / total).toFixed(3), cada_segundo: gears.join(" ") }));
