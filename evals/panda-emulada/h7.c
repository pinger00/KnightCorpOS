// Una Red Panda por dentro: un Cortex-M7 (STM32H725) que ejecuta los binarios DE VERDAD de la panda, instrucción a instrucción.
// No hay nada del firmware escrito aquí: solo el procesador, la memoria flash, el USB y los registros que esos binarios miran.
// Una instrucción o una espera que no conozca para la prueba (pv_error), nunca se inventa el resultado.
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include <sys/mman.h>
typedef uint8_t u8; typedef uint16_t u16; typedef uint32_t u32; typedef int32_t i32; typedef uint64_t u64; typedef int64_t i64;

static u8 flash[0x100000], sysmem[0x20000], itcm[0x10000], dtcm[0x20000], axi[0x50000], s12[0x8000], s4[0x4000], bk[0x1000], *per, ppb[0x10000];
static u32 R[16], itst, primask, xpsr_exc; static int N, Z, C, V; static union { float f[32]; u32 u[32]; double d[16]; u64 q[16]; } F; static u32 fpscr;
static u64 ticks, tick12, tick6, wake; static int resetea, espera_wfi; static char err[200]; static int muerto;
int pv_mv = 5236, pv_ign = 0; int pv_reinicios, pv_borrados[8], pv_mal_escrito, pv_escritos;
// flash
static u32 fcr = 1, fkey, wb[8], wbase, wmask; static int cerrada_del_todo;
// usb
static u8 fifo_rx[64]; static int frx, frxn; static u32 rxst; static u8 tx[4][256]; static int txn[4], txlen[4], txlisto[4];
// can: tres FDCAN; lo que sale queda en salen[] y lo que entra se mete con pv_can_mete
static struct { int bus; u32 h[2]; u8 d[8]; } salen[1024]; static int salm, saln; static int cput[3], cget[3], cfl[3];
int pv_can_mudo, pv_can_velocidad, pv_can_perdidos;
static const u32 CAN[3] = { 0x4000A000u, 0x4000A400u, 0x4000D400u };
#define P(a) (*(u32 *)(per + ((a) - 0x40000000u)))
#define B(a) (*(u32 *)(ppb + ((a) - 0xE0000000u - 0x0000u & 0xFFFF)))
#define OTG 0x40040000u
#define FALLA(...) do { if (!muerto) { snprintf(err, sizeof err, __VA_ARGS__); muerto = 1; } } while (0)

static void commit(void) {      // la flash solo pasa de 1 a 0: escribir sin borrar estropea
  for (int i = 0; i < 8; i++) if (wmask >> i & 1) { u32 *p = (u32 *)(flash + wbase + i * 4); if (*p != 0xFFFFFFFFu) pv_mal_escrito++; *p &= wb[i]; pv_escritos += 4; }
  wmask = 0;
}
static int cancual(u32 w) { for (int i = 0; i < 3; i++) if (w - CAN[i] < 0x400) return i; return -1; }
static int kbps(int c) { u32 t = P(CAN[c] + 0x1C); return 80000 / ((t >> 16 & 0x1FF) + 1) / (3 + (t >> 8 & 0xFF) + (t & 0x7F)); }
static u32 per_r(u32 a) {
  int cn = cancual(a & ~3u);
  if (cn >= 0) switch (a & 0x3FC) { case 0xA4: return cfl[cn] | cget[cn] << 8 | cput[cn] << 16 | (u32)(cfl[cn] == 46) << 24; case 0xC4: return 1; case 0x40: case 0x44: return 0; }
  u32 v = P(a & ~3u);
  switch (a & ~3u) {
    case 0x58024400: { u32 r = v; r |= (v & 1) << 2 | (v & 1u << 7) << 1 | (v & 1u << 12) << 1 | (v & 1u << 16) << 1 | (v & 1u << 24) << 1 | (v & 1u << 26) << 1 | (v & 1u << 28) << 1; return r; }
    case 0x58024410: return (v & ~0x38u) | (v & 7) << 3;
    case 0x58024804: return v | 1u << 13 | (P(0x58024818) & 0xC000);
    case 0x58024818: return v | 1u << 13;
    case 0x58000424 + 0x100: return v;
    case 0x5C001000: return 0x483;
    case 0x52002004: return 0;
    case 0x5200200C: return fcr;
    case 0x52002010: return wmask ? 2 : 0;
    case 0x40000024: return (u32)(ticks / 120);
    case 0x40022000: case 0x40022100: return 1u << 12 | 1 << 3 | 1 << 2 | 1;
    case 0x40022008: case 0x40022108: return v & ~(1u << 31 | 1u << 2);
    case 0x40022040: case 0x40022140: { int ch = P((a & ~0xFFu) + 0x30) >> 6 & 31, adc2 = (a & 0x100) != 0;
      if (adc2 && ch == 17) return 24000;
      if (ch == 2) return (u32)((u64)pv_mv * 65535 / 11 / 3300);
      if (ch == 4 || ch == 17 || ch == 16) return pv_ign == 1 ? (ch == 4 ? 65535 * 10 / 33 / 10 : 0) : 65535;
      return 0; }
    case OTG + 0x10: return 1u << 31;
    case OTG + 0x14: return v;
    case OTG + 0x1C: return rxst;
    case OTG + 0x20: { P(OTG + 0x14) &= ~(1u << 4); return rxst; }
    case OTG + 0x42C: return 0;
  }
  if (a >= 0x58020000 && a < 0x58022000 && (a & 0x3FC) == 0x10) return 0;      // pines al aire o a masa: así se reconoce una Red Panda
  if (a >= OTG + 0x1000 && a < OTG + 0x10000) { u32 r = 0; if (frx < frxn) memcpy(&r, fifo_rx + frx, 4), frx += 4; return r; }
  if (a >= OTG + 0x900 && a < OTG + 0xB00 && (a & 0x1F) == 0x18) return 0x200;
  return v;
}
static void per_w(u32 a, u32 v, u32 m) {   // m: máscara de bytes
  u32 w = a & ~3u, *p = &P(w), nv = (*p & ~m) | (v & m);
  if (w >= OTG + 0x1000 && w < OTG + 0x10000) { int e = (w - OTG) / 0x1000 - 1; if (e < 4 && txn[e] < 256) { memcpy(tx[e] + txn[e], &nv, 4); txn[e] += 4; } return; }
  if (w >= 0x40010000 && w < 0x40010000) return;
  switch (w) {
    case 0x52002004: if (cerrada_del_todo) return; if (nv == 0x45670123) fkey = 1; else if (nv == 0xCDEF89AB && fkey == 1) { fcr &= ~1u; fkey = 0; } else cerrada_del_todo = 1; return;
    case 0x5200200C: if (fcr & 1) return; fcr = nv & ~(1u << 7 | 1u << 6);
      if (nv & 1u << 6) commit();
      if ((nv & 1u << 7) && (nv & 4)) { int s = nv >> 8 & 7; memset(flash + s * 0x20000, 0xFF, 0x20000); pv_borrados[s]++; wmask = 0; }
      return;
    case OTG + 0x14: *p &= ~(v & m); return;
    case OTG + 0x10: return;
    case 0x40001810: case 0x40001010: case 0x40000010: case 0x40010010: case 0x40010410: *p &= nv; return;
  }
  int cn = cancual(w);
  if (cn >= 0) switch (w & 0x3FF) {
    case 0x50: *p &= ~(v & m); return;
    case 0xA8: { int k = ((nv & 63) + 1) % 46; cfl[cn] -= (k - cget[cn] + 46) % 46; if (cfl[cn] < 0) cfl[cn] = 0; cget[cn] = k; return; }
    case 0xD0: { u32 c = P(CAN[cn] + 0x18), b = 0x4000AC00 + cn * 3384 + 46 * 72;
      if (c & 0x21) pv_can_mudo++;                         // en silencio o parada no sale nada al cable
      else if (kbps(cn) != 500) pv_can_velocidad++;
      else if (saln - salm == 1024) pv_can_perdidos++;
      else { int i = saln++ & 1023; salen[i].bus = cn; salen[i].h[0] = P(b); salen[i].h[1] = P(b + 4); memcpy(salen[i].d, per + (b + 8 - 0x40000000u), 8); }
      P(CAN[cn] + 0x50) |= 1u << 11 | 1u << 9; return; }
  }
  if (w >= OTG + 0x900 && w < OTG + 0xD00 && (w & 0x1F) == 8) { *p &= ~(v & m); return; }
  if (w >= OTG + 0x900 && w < OTG + 0xB00) { int e = (w - OTG - 0x900) / 0x20; if (e < 4 && (w & 0x1F) == 0x10) { txn[e] = 0; txlen[e] = nv & 0x7FFFF; } if (e < 4 && (w & 0x1F) == 0) { if (nv & 1u << 31) txlisto[e] = 1; nv &= ~(1u << 26 | 1u << 27 | 1u << 31); } }
  if (w >= OTG + 0xB00 && w < OTG + 0xD00 && (w & 0x1F) == 0) { if (nv & 1u << 26) nv &= ~(1u << 17); if (nv & 1u << 27) nv |= 1u << 17; nv &= ~(1u << 26 | 1u << 27); }
  *p = nv;
}
static void ppb_w(u32 a, u32 v) {
  if (a >= 0xE000E100 && a < 0xE000E120) { B(a) |= v; return; }
  if (a >= 0xE000E180 && a < 0xE000E1A0) { B(a - 0x80) &= ~v; return; }
  if (a >= 0xE000E200 && a < 0xE000E220) { B(a) |= v; return; }
  if (a >= 0xE000E280 && a < 0xE000E2A0) { B(a - 0x80) &= ~v; return; }
  if (a == 0xE000ED0C) { if ((v >> 16) == 0x5FA && (v & 4)) resetea = 1; return; }
  B(a) = v;
}
static u8 *mem(u32 a, u32 n, int esc) {
  if (a - 0x08000000u < sizeof flash) return esc ? NULL : flash + (a - 0x08000000u);
  if (a < sizeof itcm) return itcm + a;                       // aquí guarda la panda sus colas CAN
  if (a - 0x20000000u < sizeof dtcm) return dtcm + (a - 0x20000000u);
  if (a - 0x24000000u < sizeof axi) return axi + (a - 0x24000000u);
  if (a - 0x30000000u < sizeof s12) return s12 + (a - 0x30000000u);
  if (a - 0x38000000u < sizeof s4) return s4 + (a - 0x38000000u);
  if (a - 0x38800000u < sizeof bk) return bk + (a - 0x38800000u);
  if (a - 0x1FF00000u < sizeof sysmem) return esc ? NULL : sysmem + (a - 0x1FF00000u);
  (void)n; return NULL;
}
static u32 rd(u32 a, int n) {
  u8 *p = mem(a, n, 0); u32 v = 0;
  if (p) { memcpy(&v, p, n); return v; }
  if (a - 0x40000000u < 0x20000000u) { v = per_r(a) >> 8 * (a & 3); return n == 4 ? v : v & ((1u << 8 * n) - 1); }
  if (a - 0xE0000000u < 0x100000u) { v = B(a & ~3u) >> 8 * (a & 3); return n == 4 ? v : v & ((1u << 8 * n) - 1); }
  FALLA("lee fuera de memoria %08x (pc %08x)", a, R[15]); return 0;
}
static void wr(u32 a, u32 v, int n) {
  u8 *p = mem(a, n, 1);
  if (p) { memcpy(p, &v, n); return; }
  if (a - 0x08000000u < sizeof flash) {
    if ((fcr & 1) || !(fcr & 2) || n != 4) { FALLA("escribe la flash sin permiso en %08x (pc %08x)", a, R[15]); return; }
    u32 o = a - 0x08000000u, b = o & ~31u; if (wmask && b != wbase) commit(); wbase = b; wb[(o & 31) / 4] = v; wmask |= 1u << (o & 31) / 4; if (wmask == 0xFF) commit(); return;
  }
  if (a - 0x40000000u < 0x20000000u) { u32 s = 8 * (a & 3), m = (n == 4 ? ~0u : (1u << 8 * n) - 1) << s; per_w(a, v << s, m); return; }
  if (a - 0xE0000000u < 0x100000u) { if (n == 4) ppb_w(a, v); else { u32 s = 8 * (a & 3), m = ((1u << 8 * n) - 1) << s; if (a >= 0xE000E400) B(a & ~3u) = (B(a & ~3u) & ~m) | (v << s & m); } return; }
  FALLA("escribe fuera de memoria %08x (pc %08x)", a, R[15]);
}

static inline void nz(u32 r) { N = r >> 31; Z = r == 0; }
static u32 adc(u32 a, u32 b, int c, int s) { u64 u = (u64)a + b + c; u32 r = (u32)u; if (s) { nz(r); C = u >> 32 & 1; V = (~(a ^ b) & (a ^ r)) >> 31; } return r; }
static u32 shf(u32 v, int t, u32 n, int *co) {     // t 0 LSL 1 LSR 2 ASR 3 ROR; n ya decodificado
  if (!n) return v;
  switch (t) {
    case 0: if (n > 32) { *co = 0; return 0; } *co = n == 32 ? v & 1 : v >> (32 - n) & 1; return n == 32 ? 0 : v << n;
    case 1: if (n > 32) { *co = 0; return 0; } *co = v >> (n - 1) & 1; return n == 32 ? 0 : v >> n;
    case 2: if (n >= 32) { *co = v >> 31; return (u32)((i32)v >> 31); } *co = v >> (n - 1) & 1; return (u32)((i32)v >> n);
    default: n &= 31; if (n) v = v >> n | v << (32 - n); *co = v >> 31; return v;
  }
}
static u32 shi(u32 v, int t, int n, int *co) {     // con inmediato: LSR/ASR #0 = 32, ROR #0 = RRX
  if (t && !n) { if (t == 3) { u32 r = (u32)C << 31 | v >> 1; *co = v & 1; return r; } n = 32; }
  return shf(v, t, n, co);
}
static int cond(int c) {
  int r; switch (c >> 1) { case 0: r = Z; break; case 1: r = C; break; case 2: r = N; break; case 3: r = V; break; case 4: r = C && !Z; break; case 5: r = N == V; break; case 6: r = !Z && N == V; break; default: return 1; }
  return c & 1 ? !r : r;
}
static struct { float f[32]; u32 s; } fsalva[4]; static int fsn;
static void excep(int num) {
  u32 sp = R[13], al = sp & 4 ? 1 : 0; sp = (sp - 32) & ~7u; u32 psr = (u32)N << 31 | Z << 30 | C << 29 | V << 28 | (itst & 3) << 25 | (itst >> 2) << 10 | 1u << 24 | al << 9 | xpsr_exc;
  u32 s[8] = { R[0], R[1], R[2], R[3], R[12], R[14], R[15], psr }; for (int i = 0; i < 8; i++) wr(sp + 4 * i, s[i], 4);
  memcpy(fsalva[fsn].f, F.f, sizeof F.f); fsalva[fsn++].s = fpscr; R[13] = sp; R[14] = 0xFFFFFFF9; xpsr_exc = num; itst = 0; R[15] = rd(B(0xE000ED08) + 4 * num, 4) & ~1u;
}
static void salta(u32 a) {
  if ((a & 0xFFFFFFE0u) == 0xFFFFFFE0u && xpsr_exc) {
    u32 sp = R[13], psr = rd(sp + 28, 4); R[0] = rd(sp, 4); R[1] = rd(sp + 4, 4); R[2] = rd(sp + 8, 4); R[3] = rd(sp + 12, 4); R[12] = rd(sp + 16, 4); R[14] = rd(sp + 20, 4); R[15] = rd(sp + 24, 4);
    N = psr >> 31; Z = psr >> 30 & 1; C = psr >> 29 & 1; V = psr >> 28 & 1; itst = (psr >> 25 & 3) | (psr >> 10 & 0x3F) << 2; xpsr_exc = psr & 0x1FF; R[13] = sp + 32 + (psr >> 9 & 1) * 4;
    fsn--; memcpy(F.f, fsalva[fsn].f, 16 * 4); fpscr = fsalva[fsn].s; return;
  }
  if (!(a & 1)) FALLA("salta a modo ARM %08x (pc %08x)", a, R[15]);
  R[15] = a & ~1u;
}
static u32 timm(u32 i12, int *co) {
  u32 b = i12 & 0xFF; if (!(i12 >> 10)) switch (i12 >> 8 & 3) { case 0: return b; case 1: return b << 16 | b; case 2: return b << 24 | b << 8; default: return b * 0x01010101u; }
  u32 n = i12 >> 7, v = 0x80 | (i12 & 0x7F); v = v >> n | v << (32 - n); *co = v >> 31; return v;
}
static int dp(int op, int S, int rn, int rd_, u32 b, int co, u32 pc) {
  u32 a = R[rn], r; (void)pc;
  switch (op) {
    case 0: r = a & b; break; case 1: r = a & ~b; break; case 2: r = rn == 15 ? b : a | b; break; case 3: r = rn == 15 ? ~b : a | ~b; break; case 4: r = a ^ b; break;
    case 8: r = adc(a, b, 0, S); if (rd_ != 15) R[rd_] = r; return 1; case 10: r = adc(a, b, C, S); R[rd_] = r; return 1; case 11: r = adc(a, ~b, C, S); R[rd_] = r; return 1;
    case 13: r = adc(a, ~b, 1, S); if (rd_ != 15) R[rd_] = r; return 1; case 14: r = adc(~a, b, 1, S); R[rd_] = r; return 1;
    default: return 0;
  }
  if (S) { nz(r); C = co; } if (rd_ != 15) R[rd_] = r; return 1;
}
#define SX(v, n) ((u32)((i32)((v) << (32 - (n))) >> (32 - (n))))

static int vfp(u32 h1, u32 h2) {
  int dbl = h2 >> 8 & 1, D = h1 >> 6 & 1, Vd = h2 >> 12 & 15, Vn = h1 & 15, Nn = h2 >> 7 & 1, M = h2 >> 5 & 1, Vm = h2 & 15; int d = dbl ? Vd : Vd << 1 | D, n = dbl ? Vn : Vn << 1 | Nn, m = dbl ? Vm : Vm << 1 | M;
  if ((h2 >> 9 & 7) != 5) return 0;
  if ((h1 & 0xFE00) == 0xEC00) {
    int Pp = h1 >> 8 & 1, U = h1 >> 7 & 1, W = h1 >> 5 & 1, L = h1 >> 4 & 1; u32 im = (h2 & 0xFF) * 4;
    if (!Pp && !U && !W) { if (!D) return 0; int rt = h2 >> 12, r2 = h1 & 15; if (dbl) { if (L) { R[rt] = (u32)F.q[Vm]; R[r2] = F.q[Vm] >> 32; } else F.q[Vm] = (u64)R[r2] << 32 | R[rt]; } else { if (L) { R[rt] = F.u[m]; R[r2] = F.u[m + 1]; } else { F.u[m] = R[rt]; F.u[m + 1] = R[r2]; } } return 1; }
    if (Pp && !W) { u32 a = Vn == 15 ? (R[15] + 4) & ~3u : R[Vn]; a = U ? a + im : a - im; int k = dbl ? d * 2 : d; for (int i = 0; i <= dbl; i++) if (L) F.u[k + i] = rd(a + 4 * i, 4); else wr(a + 4 * i, F.u[k + i], 4); return 1; }
    u32 a = R[Vn]; if (!U) a -= im; if (W) R[Vn] = U ? a + im : a; int k = dbl ? d * 2 : d; for (u32 i = 0; i < im / 4; i++) if (L) F.u[k + i] = rd(a + 4 * i, 4); else wr(a + 4 * i, F.u[k + i], 4); return 1;
  }
  if ((h1 & 0xFF00) == 0xEE00 && (h2 & 0x10)) {
    int op = h1 >> 5 & 7, L = h1 >> 4 & 1, rt = h2 >> 12;
    if (!dbl && op == 0) { if (L) R[rt] = F.u[n]; else F.u[n] = R[rt]; return 1; }
    if (!dbl && op == 7) { if (L) { if (rt == 15) { N = fpscr >> 31; Z = fpscr >> 30 & 1; C = fpscr >> 29 & 1; V = fpscr >> 28 & 1; } else R[rt] = fpscr; } else fpscr = R[rt]; return 1; }
    if (dbl && op <= 1 && !(h2 & 0x60)) { int k = Vn * 2 + op; if (L) R[rt] = F.u[k]; else F.u[k] = R[rt]; return 1; }
    return 0;
  }
  if ((h1 & 0xFF00) == 0xFE00) {
    if (!(h1 & 0x80)) { static const int cc[4] = { 0, 6, 10, 12 }; int t = cond(cc[h1 >> 4 & 3]); if (dbl) F.d[d] = F.d[t ? n : m]; else F.f[d] = F.f[t ? n : m]; return 1; }
    if ((h1 & 0xB0) == 0x80) { int mn = h2 >> 6 & 1; if (dbl) F.d[d] = mn ? fmin(F.d[n], F.d[m]) : fmax(F.d[n], F.d[m]); else F.f[d] = mn ? fminf(F.f[n], F.f[m]) : fmaxf(F.f[n], F.f[m]); return 1; }
    return 0;
  }
  if ((h1 & 0xFF00) != 0xEE00) return 0;
  int o = h1 >> 4 & 0xB, s = h2 >> 6 & 1;
#define OPF(T, A) switch (o) { case 0: A[d] = s ? A[d] - A[n] * A[m] : A[d] + A[n] * A[m]; return 1; case 1: A[d] = s ? -A[d] - A[n] * A[m] : -A[d] + A[n] * A[m]; return 1; case 2: A[d] = s ? -(A[n] * A[m]) : A[n] * A[m]; return 1; case 3: A[d] = s ? A[n] - A[m] : A[n] + A[m]; return 1; \
   case 8: if (s) return 0; A[d] = A[n] / A[m]; return 1; case 10: A[d] = T(s ? -A[n] : A[n], A[m], A[d]); return 1; case 9: A[d] = T(s ? -A[n] : A[n], A[m], -A[d]); return 1; }
  if (o != 11) { if (dbl) OPF(fma, F.d) else OPF(fmaf, F.f) return 0; }
  if (!s) { u32 i = (h1 & 15) << 4 | (h2 & 15); if (dbl) F.q[d] = (u64)(i >> 7) << 63 | (u64)((i >> 6 & 1) ? 0x3FC : 0x400) << 52 | (u64)(i & 0x3F) << 48; else F.u[d] = (i >> 7) << 31 | ((i >> 6 & 1) ? 0x3Eu << 24 | (i & 0x3F) << 19 : 0x40000000u | (i & 0x3F) << 19); return 1; }
  int q = h1 & 15, t = h2 >> 7 & 1; int sd = Vd << 1 | D, sm = Vm << 1 | M;
  switch (q) {
    case 0: if (dbl) F.d[d] = t ? fabs(F.d[m]) : F.d[m]; else F.f[d] = t ? fabsf(F.f[m]) : F.f[m]; return 1;
    case 1: if (dbl) F.d[d] = t ? sqrt(F.d[m]) : -F.d[m]; else F.f[d] = t ? sqrtf(F.f[m]) : -F.f[m]; return 1;
    case 4: case 5: { double x = dbl ? F.d[d] : F.f[d], y = q == 5 ? 0 : dbl ? F.d[m] : F.f[m]; fpscr = (fpscr & 0x0FFFFFFF) | (isnan(x) || isnan(y) ? 3u : x == y ? 6u : x < y ? 8u : 2u) << 28; return 1; }
    case 7: if (!t) return 0; if (dbl) F.f[sd] = (float)F.d[m]; else F.d[Vd] = F.f[m]; return 1;
    case 8: if (dbl) F.d[d] = t ? (double)(i32)F.u[sm] : (double)F.u[sm]; else F.f[d] = t ? (float)(i32)F.u[sm] : (float)F.u[sm]; return 1;
    case 12: case 13: { double x = dbl ? F.d[m] : F.f[m]; if (!t) x = nearbyint(x); u32 r; if (isnan(x)) r = 0; else if (q == 12) r = x <= 0 ? 0 : x >= 4294967295.0 ? ~0u : (u32)x; else r = x <= -2147483648.0 ? 0x80000000u : x >= 2147483647.0 ? 0x7FFFFFFFu : (u32)(i32)x; F.u[sd] = r; return 1; }
  }
  return 0;
}

static int t32(u32 h1, u32 h2) {
  u32 pc = R[15]; int rn = h1 & 15, rt = h2 >> 12, rdd = h2 >> 8 & 15, rm = h2 & 15, S = h1 >> 4 & 1;
  if ((h1 & 0xEC00) == 0xEC00) return vfp(h1, h2);
  if ((h1 & 0xFE00) == 0xE800) {
    if (!(h1 & 0x40)) { int L = S, W = h1 >> 5 & 1, db = (h1 >> 7 & 3) == 2; int c = __builtin_popcount(h2); u32 a = db ? R[rn] - 4 * c : R[rn], fin = db ? a : a + 4 * c, sal = 0; int hay = 0;
      for (int i = 0; i < 16; i++) if (h2 >> i & 1) { if (L) { u32 v = rd(a, 4); if (i == 15) { sal = v; hay = 1; } else R[i] = v; } else wr(a, R[i], 4); a += 4; }
      if (W && !(L && h2 >> rn & 1)) R[rn] = fin; if (hay) salta(sal); return 1; }
    int o1 = h1 >> 7 & 3, o2 = h1 >> 4 & 3, r2 = rdd; u32 im = (h2 & 0xFF) * 4;
    if (o1 == 0 && o2 == 0) { wr(R[rn] + im, R[rt], 4); R[r2] = 0; return 1; } if (o1 == 0 && o2 == 1) { R[rt] = rd(R[rn] + im, 4); return 1; }
    if (o1 == 1 && !(o2 & 2)) { int k = h2 >> 4 & 15; if (o2 == 1 && k <= 1) { u32 b = rn == 15 ? pc : R[rn]; u32 v = k ? rd(b + R[rm] * 2, 2) : rd(b + R[rm], 1); R[15] = pc + 2 * v; return 1; }
      int n = (k & 3) == 0 ? 1 : (k & 3) == 1 ? 2 : 4; if ((k & 0xC) == 4) { if (o2) R[rt] = rd(R[rn], n); else { wr(R[rn], R[rt], n); R[rm] = 0; } return 1; } if ((k & 0xC) == 8 || (k & 0xC) == 12) { if (o2) R[rt] = rd(R[rn], n); else { wr(R[rn], R[rt], n); if (k & 4) R[rm] = 0; } return 1; } return 0; }
    { int Pp = h1 >> 8 & 1, U = h1 >> 7 & 1, W = h1 >> 5 & 1; u32 b = rn == 15 ? pc & ~3u : R[rn], o = U ? b + im : b - im, a = Pp ? o : b; if (S) { u32 x = rd(a, 4), y = rd(a + 4, 4); R[rt] = x; R[r2] = y; } else { wr(a, R[rt], 4); wr(a + 4, R[r2], 4); } if (W) R[rn] = o; return 1; }
  }
  if ((h1 & 0xFE00) == 0xEA00) { int op = h1 >> 5 & 15, co = C, ty = h2 >> 4 & 3, n = (h2 >> 12 & 7) << 2 | (h2 >> 6 & 3);
    if (op == 6) { u32 b = ty & 2 ? shi(R[rm], 2, n, &co) : shf(R[rm], 0, n, &co); R[rdd] = ty & 2 ? (R[rn] & 0xFFFF0000u) | (b & 0xFFFF) : (R[rn] & 0xFFFF) | (b & 0xFFFF0000u); return 1; }
    u32 b = shi(R[rm], ty, n, &co); return dp(op, S, rn, rdd, b, co, pc); }
  if ((h1 & 0xF800) == 0xF000 && !(h2 & 0x8000)) {
    u32 i12 = (h1 >> 10 & 1) << 11 | (h2 >> 12 & 7) << 8 | (h2 & 0xFF);
    if (!(h1 & 0x200)) { int co = C; u32 b = timm(i12, &co); return dp(h1 >> 5 & 15, S, rn, rdd, b, co, pc); }
    int op = h1 >> 4 & 31, lsb = (h2 >> 12 & 7) << 2 | (h2 >> 6 & 3), w = h2 & 31;
    switch (op) {
      case 0: R[rdd] = (rn == 15 ? pc & ~3u : R[rn]) + i12; return 1; case 10: R[rdd] = (rn == 15 ? pc & ~3u : R[rn]) - i12; return 1;
      case 4: R[rdd] = (u32)rn << 12 | i12; return 1; case 12: R[rdd] = (R[rdd] & 0xFFFF) | ((u32)rn << 12 | i12) << 16; return 1;
      case 20: R[rdd] = SX(R[rn] >> lsb, w + 1); return 1; case 28: R[rdd] = R[rn] >> lsb & (w == 31 ? ~0u : (1u << (w + 1)) - 1); return 1;
      case 22: { int an = w - lsb + 1; u32 m = (an == 32 ? ~0u : (1u << an) - 1) << lsb; R[rdd] = (R[rdd] & ~m) | (rn == 15 ? 0 : R[rn] << lsb & m); return 1; }
      case 16: case 18: { int co; i32 v = (i32)shi(R[rn], op == 18 ? 2 : 0, lsb, &co); i32 hi = (i32)((1u << w) - 1), lo = -hi - 1; R[rdd] = v > hi ? hi : v < lo ? lo : v; return 1; }
      case 24: case 26: { int co; i32 v = (i32)shi(R[rn], op == 26 ? 2 : 0, lsb, &co); i32 hi = w == 31 ? 0x7FFFFFFF : (i32)((1u << w) - 1); R[rdd] = v < 0 ? 0 : v > hi ? hi : v; return 1; }
    } return 0;
  }
  if ((h1 & 0xF800) == 0xF000) {
    u32 s = h1 >> 10 & 1, j1 = h2 >> 13 & 1, j2 = h2 >> 11 & 1;
    if (h2 & 0x1000) { u32 o = s << 24 | (u32)!(j1 ^ s) << 23 | (u32)!(j2 ^ s) << 22 | (h1 & 0x3FF) << 12 | (h2 & 0x7FF) << 1; o = SX(o, 25); if (h2 & 0x4000) R[14] = pc | 1; R[15] = pc + o; return 1; }
    if (h2 & 0x4000) return 0;
    if ((h1 & 0x380) != 0x380) { if (cond(h1 >> 6 & 15)) R[15] = pc + SX(s << 20 | j2 << 19 | j1 << 18 | (h1 & 0x3F) << 12 | (h2 & 0x7FF) << 1, 21); return 1; }
    if ((h1 & 0xFFE0) == 0xF380) { int y = h2 & 0xFF; if (y == 16) primask = R[rn] & 1; else if (y == 8) R[13] = R[rn]; else if (y == 0) { N = R[rn] >> 31; Z = R[rn] >> 30 & 1; C = R[rn] >> 29 & 1; V = R[rn] >> 28 & 1; } else if (y != 20 && y != 17 && y != 19 && y != 9) return 0; return 1; }
    if ((h1 & 0xFFE0) == 0xF3E0) { int y = h2 & 0xFF; if (y == 16) R[rdd] = primask; else if (y == 8) R[rdd] = R[13]; else if (y <= 3) R[rdd] = (u32)N << 31 | Z << 30 | C << 29 | V << 28; else if (y >= 5 && y <= 7) R[rdd] = xpsr_exc; else if (y == 20 || y == 17 || y == 19 || y == 9) R[rdd] = 0; else return 0; return 1; }
    if (h1 == 0xF3BF) return 1; if (h1 == 0xF3AF) { if ((h2 & 0xFF) == 3) espera_wfi = 1; return (h2 & 0xFF) < 5; } return 0;
  }
  if ((h1 & 0xFE00) == 0xF800) { int sz = 1 << (h1 >> 5 & 3), sg = h1 >> 8 & 1; if (sz == 8) return 0; u32 a, b = R[rn];
    if (rn == 15) { if (!S) return 0; a = h1 & 0x80 ? (pc & ~3u) + (h2 & 0xFFF) : (pc & ~3u) - (h2 & 0xFFF); }
    else if (h1 & 0x80) a = b + (h2 & 0xFFF);
    else if (!(h2 & 0xFC0)) a = b + (R[rm] << (h2 >> 4 & 3));
    else if (h2 & 0x800) { int Pp = h2 >> 10 & 1, U = h2 >> 9 & 1, W = h2 >> 8 & 1; u32 o = U ? b + (h2 & 0xFF) : b - (h2 & 0xFF); a = Pp ? o : b; if (S) { if (sz != 4 && rt == 15) return 1; u32 v = rd(a, sz); if (W) R[rn] = o; if (rt == 15) salta(v); else R[rt] = sg ? SX(v, sz * 8) : v; } else { wr(a, R[rt], sz); if (W) R[rn] = o; } return 1; }
    else return 0;
    if (S) { if (sz != 4 && rt == 15) return 1; u32 v = rd(a, sz); if (rt == 15) salta(v); else R[rt] = sg ? SX(v, sz * 8) : v; } else wr(a, R[rt], sz); return 1; }
  if ((h1 & 0xFF00) == 0xFA00) {
    if ((h2 & 0xF000) != 0xF000) return 0;
    if (!(h1 & 0x80) && !(h2 & 0xF0)) { int co = C; u32 r = shf(R[rn], h1 >> 5 & 3, R[rm] & 0xFF, &co); if (S) { nz(r); C = co; } R[rdd] = r; return 1; }
    if (!(h1 & 0x80) && (h2 & 0x80)) { u32 v = R[rm]; int k = (h2 >> 4 & 3) * 8; if (k) v = v >> k | v << (32 - k); u32 b = rn == 15 ? 0 : R[rn]; switch (h1 >> 4 & 7) { case 0: R[rdd] = b + SX(v, 16); return 1; case 1: R[rdd] = b + (v & 0xFFFF); return 1; case 4: R[rdd] = b + SX(v, 8); return 1; case 5: R[rdd] = b + (v & 0xFF); return 1; } return 0; }
    if ((h1 & 0xF0) == 0x90 && (h2 & 0xC0) == 0x80) { u32 v = R[rm]; switch (h2 >> 4 & 3) { case 0: v = __builtin_bswap32(v); break; case 1: v = (v & 0xFF00FF) << 8 | (v >> 8 & 0xFF00FF); break; case 2: { u32 r = 0; for (int i = 0; i < 32; i++) r |= (v >> i & 1) << (31 - i); v = r; break; } default: v = (u32)(i32)(int16_t)((v & 0xFF) << 8 | (v >> 8 & 0xFF)); } R[rdd] = v; return 1; }
    if ((h1 & 0xF0) == 0xB0 && (h2 & 0xF0) == 0x80) { R[rdd] = R[rm] ? __builtin_clz(R[rm]) : 32; return 1; }
    return 0;
  }
  if ((h1 & 0xFF80) == 0xFB00) { int ra = rt, o = h1 >> 4 & 7, k = h2 >> 4 & 15; u32 a = ra == 15 ? 0 : R[ra];
    if (o == 0 && k == 0) { R[rdd] = R[rn] * R[rm] + a; return 1; } if (o == 0 && k == 1) { R[rdd] = R[ra] - R[rn] * R[rm]; return 1; }
    if (o == 1 && k < 4) { i32 x = (int16_t)(k & 2 ? R[rn] >> 16 : R[rn]), y = (int16_t)(k & 1 ? R[rm] >> 16 : R[rm]); R[rdd] = (u32)(x * y) + a; return 1; }
    if (o == 3 && k < 2) { i32 y = (int16_t)(k ? R[rm] >> 16 : R[rm]); R[rdd] = (u32)(((i64)(i32)R[rn] * y) >> 16) + a; return 1; }
    if (o == 5) { i64 p = (i64)(i32)R[rn] * (i32)R[rm] + ((i64)a << 32); if (k == 1) p += 0x80000000LL; else if (k) return 0; R[rdd] = (u32)(p >> 32); return 1; } return 0; }
  if ((h1 & 0xFF80) == 0xFB80) { int lo = rt, hi = rdd, o = h1 >> 4 & 7, k = h2 >> 4 & 15; u64 ac = (u64)R[hi] << 32 | R[lo], r;
    if (o == 1 && k == 15) { i32 x = R[rn], y = R[rm]; R[rdd] = !y ? 0 : x == INT32_MIN && y == -1 ? (u32)x : (u32)(x / y); return 1; } if (o == 3 && k == 15) { R[rdd] = R[rm] ? R[rn] / R[rm] : 0; return 1; }
    if (o == 0 && !k) r = (u64)((i64)(i32)R[rn] * (i32)R[rm]); else if (o == 2 && !k) r = (u64)R[rn] * R[rm]; else if (o == 4 && !k) r = ac + (u64)((i64)(i32)R[rn] * (i32)R[rm]); else if (o == 6 && !k) r = ac + (u64)R[rn] * R[rm]; else if (o == 6 && k == 6) r = (u64)R[rn] * R[rm] + R[hi] + R[lo]; else return 0;
    R[lo] = (u32)r; R[hi] = r >> 32; return 1; }
  return 0;
}
static int t16(u32 h, int S) {
  int d = h & 7, n = h >> 3 & 7, m = h >> 6 & 7, k = h >> 8 & 7, i5 = h >> 6 & 31, co = C; u32 i8 = h & 0xFF, r, a, pc = R[15] + 2;   // R[15] ya apunta a la siguiente
  switch (h >> 11) {
    case 0: case 1: case 2: r = (h >> 11) == 0 ? shf(R[n], 0, i5, &co) : shi(R[n], h >> 11, i5, &co); if (S) { nz(r); C = co; } R[d] = r; return 1;
    case 3: { u32 b = h & 0x400 ? (u32)m : R[m]; R[d] = h & 0x200 ? adc(R[n], ~b, 1, S) : adc(R[n], b, 0, S); return 1; }
    case 4: R[k] = i8; if (S) nz(i8); return 1; case 5: adc(R[k], ~i8, 1, 1); return 1; case 6: R[k] = adc(R[k], i8, 0, S); return 1; case 7: R[k] = adc(R[k], ~i8, 1, S); return 1;
    case 8: if (!(h & 0x400)) { u32 b = R[n]; a = R[d]; switch (h >> 6 & 15) {
        case 0: r = a & b; break; case 1: r = a ^ b; break; case 2: case 3: case 4: case 7: { int op = h >> 6 & 15; r = shf(a, op == 7 ? 3 : op - 2, b & 0xFF, &co); if (S) C = co; break; }
        case 5: R[d] = adc(a, b, C, S); return 1; case 6: R[d] = adc(a, ~b, C, S); return 1; case 8: nz(a & b); return 1; case 9: R[d] = adc(~b, 0, 1, S); return 1; case 10: adc(a, ~b, 1, 1); return 1; case 11: adc(a, b, 0, 1); return 1;
        case 12: r = a | b; break; case 13: r = a * b; break; case 14: r = a & ~b; break; default: r = ~b; } if (S) nz(r); R[d] = r; return 1; }
      { int dn = d | (h >> 4 & 8), mm = h >> 3 & 15; u32 b = mm == 15 ? pc : R[mm]; switch (h >> 8 & 3) { case 0: r = (dn == 15 ? pc : R[dn]) + b; if (dn == 15) R[15] = r & ~1u; else R[dn] = r; return 1; case 1: adc(R[dn], ~b, 1, 1); return 1; case 2: if (dn == 15) R[15] = b & ~1u; else R[dn] = b; return 1; default: { u32 t = b; if (h & 0x80) R[14] = R[15] | 1; salta(t); return 1; } } }
    case 9: R[k] = rd((pc & ~3u) + i8 * 4, 4); return 1;
    case 10: case 11: a = R[n] + R[m]; switch (h >> 9 & 7) { case 0: wr(a, R[d], 4); break; case 1: wr(a, R[d], 2); break; case 2: wr(a, R[d], 1); break; case 3: R[d] = SX(rd(a, 1), 8); break; case 4: R[d] = rd(a, 4); break; case 5: R[d] = rd(a, 2); break; case 6: R[d] = rd(a, 1); break; default: R[d] = SX(rd(a, 2), 16); } return 1;
    case 12: wr(R[n] + i5 * 4, R[d], 4); return 1; case 13: R[d] = rd(R[n] + i5 * 4, 4); return 1; case 14: wr(R[n] + i5, R[d], 1); return 1; case 15: R[d] = rd(R[n] + i5, 1); return 1; case 16: wr(R[n] + i5 * 2, R[d], 2); return 1; case 17: R[d] = rd(R[n] + i5 * 2, 2); return 1;
    case 18: wr(R[13] + i8 * 4, R[k], 4); return 1; case 19: R[k] = rd(R[13] + i8 * 4, 4); return 1; case 20: R[k] = (pc & ~3u) + i8 * 4; return 1; case 21: R[k] = R[13] + i8 * 4; return 1;
    case 22: case 23:
      if ((h & 0xFF00) == 0xB000) { u32 i = (h & 0x7F) * 4; R[13] += h & 0x80 ? -i : i; return 1; }
      if ((h & 0xF500) == 0xB100) { u32 i = (h >> 9 & 1) << 6 | (h >> 3 & 31) << 1; if ((R[d] == 0) != (h >> 11 & 1)) R[15] = pc + i; return 1; }
      if ((h & 0xFF00) == 0xB200) { u32 v = R[n]; switch (h >> 6 & 3) { case 0: v = SX(v, 16); break; case 1: v = SX(v, 8); break; case 2: v &= 0xFFFF; break; default: v &= 0xFF; } R[d] = v; return 1; }
      if ((h & 0xFE00) == 0xB400) { int c = __builtin_popcount(h & 0x1FF); a = R[13] -= 4 * c; for (int i = 0; i < 8; i++) if (h >> i & 1) { wr(a, R[i], 4); a += 4; } if (h & 0x100) wr(a, R[14], 4); return 1; }
      if ((h & 0xFE00) == 0xBC00) { a = R[13]; for (int i = 0; i < 8; i++) if (h >> i & 1) { R[i] = rd(a, 4); a += 4; } if (h & 0x100) { u32 t = rd(a, 4); R[13] = a + 4; salta(t); } else R[13] = a; return 1; }
      if ((h & 0xFFE8) == 0xB660) { if (h & 2) primask = h >> 4 & 1; return 1; }
      if ((h & 0xFF00) == 0xBA00) { u32 v = R[n]; switch (h >> 6 & 3) { case 0: v = __builtin_bswap32(v); break; case 1: v = (v & 0xFF00FF) << 8 | (v >> 8 & 0xFF00FF); break; case 3: v = (u32)(i32)(int16_t)((v & 0xFF) << 8 | (v >> 8 & 0xFF)); break; default: return 0; } R[d] = v; return 1; }
      if ((h & 0xFF00) == 0xBF00) { if (h & 15) itst = h & 0xFF; else if ((h >> 4 & 15) == 3) espera_wfi = 1; return 1; }
      return 0;
    case 24: a = R[k]; for (int i = 0; i < 8; i++) if (h >> i & 1) { wr(a, R[i], 4); a += 4; } R[k] = a; return 1;
    case 25: { a = R[k]; for (int i = 0; i < 8; i++) if (h >> i & 1) { R[i] = rd(a, 4); a += 4; } if (!(h >> k & 1)) R[k] = a; return 1; }
    case 26: case 27: { int c = h >> 8 & 15; if (c >= 14) return 0; if (cond(c)) R[15] = pc + SX(i8 << 1, 9); return 1; }
    case 28: R[15] = pc + SX((h & 0x7FF) << 1, 12); return 1;
  } return 0;
}

static void arranca(void) {
  memset(per, 0, 0x60000); memset(per + 0x12000000, 0, 0x10000); memset(per + 0x18000000, 0, 0x40000); memset(ppb, 0, sizeof ppb); memset(R, 0, sizeof R);
  P(0x58024400) = 1; P(0x4000A018) = P(0x4000A418) = P(0x4000D418) = 1; P(0x58000524) = 5; *(u16 *)(sysmem + 0x1E860) = 1500; P(OTG + 0x804) = 2;
  N = Z = C = V = 0; itst = primask = xpsr_exc = fpscr = 0; fsn = 0; fcr = 1; fkey = 0; cerrada_del_todo = 0; wmask = 0; resetea = espera_wfi = 0; tick12 = tick6 = ticks; memset(txlisto, 0, sizeof txlisto); frx = frxn = 0; memset(cput, 0, 12); memset(cget, 0, 12); memset(cfl, 0, 12); salm = saln = 0;
  B(0xE000ED08) = 0x08000000; R[13] = rd(0x08000000, 4); R[15] = rd(0x08000004, 4) & ~1u; pv_reinicios++;
}
static int irq(void) {
  if (P(OTG + 0x14) & P(OTG + 0x18) && P(OTG + 8) & 1 && B(0xE000E100 + 4 * (77 / 32)) >> 77 % 32 & 1) return 77;
  if (P(0x40001810) & 1 && P(0x4000180C) & 1 && B(0xE000E104) >> (43 - 32) & 1) return 43;
  if (P(0x40001010) & 1 && P(0x4000100C) & 1 && B(0xE000E104) >> (54 - 32) & 1) return 54;
  static const u8 q[3][2] = { { 19, 21 }, { 20, 22 }, { 159, 160 } };
  for (int i = 0; i < 3; i++) { u32 a = P(CAN[i] + 0x50) & P(CAN[i] + 0x54), l = P(CAN[i] + 0x58), e = P(CAN[i] + 0x5C);
    if (a & ~l && e & 1 && B(0xE000E100 + 4 * (q[i][0] / 32)) >> q[i][0] % 32 & 1) return q[i][0];
    if (a & l && e & 2 && B(0xE000E100 + 4 * (q[i][1] / 32)) >> q[i][1] % 32 & 1) return q[i][1]; }
  return -1;
}
/** Ejecuta hasta n instrucciones; para antes si pasa algo de USB (hasta != 0) o se reinicia. */
static void corre(u64 n, int hasta) {
  u64 fin = ticks + n;
  while (ticks < fin && !muerto) {
    if (resetea) { arranca(); return; }
    if (hasta && txlisto[hasta - 1]) return;
    if (!(ticks & 63) || espera_wfi) {
      if (espera_wfi) ticks += 4096; 
      if (P(0x40001800) & 1 && ticks - tick12 > 15000000) { tick12 = ticks; P(0x40001810) |= 1; }
      if (P(0x40001000) & 1 && ticks - tick6 > 120000000) { tick6 = ticks; P(0x40001010) |= 1; }
      int q = irq(); if (q >= 0) espera_wfi = 0;
      if (q >= 0 && !primask && !xpsr_exc) excep(16 + q);
      if (espera_wfi) continue;
    }
    ticks++;
    u32 pc = R[15]; u8 *p = mem(pc, 4, 0); if (!p) { FALLA("ejecuta fuera de memoria %08x (lr %08x)", pc, R[14]); return; }
    u16 h1, h2; memcpy(&h1, p, 2); int largo = h1 >> 11 > 28, ok = 1, enit = itst & 15 ? 1 : 0, hace = !enit || cond(itst >> 4); 
    if (enit) { if (itst & 7) itst = (itst & 0xE0) | (itst << 1 & 0x1F); else itst = 0; }
    R[15] = pc + (largo ? 4 : 2);
    if (hace) { if (largo) { memcpy(&h2, p + 2, 2); ok = t32(h1, h2); } else ok = t16(h1, !enit); }
    if (!ok) { memcpy(&h2, p + 2, 2); FALLA("no conozco la instrucción %04x %04x en %08x", h1, h2, pc); }
  }
  if (resetea) arranca();
}
// ------------------------------------------------------------------------------------------- lo que se ve desde fuera
const char *pv_error(void) { return muerto ? err : ""; }
u8 *pv_flash(void) { return flash; }
u32 pv_pc(void) { return R[15]; }
void pv_nueva(const u8 *arr, int na, const u8 *app, int nb, const u8 *uid) {
  if (!per) per = mmap(NULL, 0x20000000, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS | MAP_NORESERVE, -1, 0);
  memset(flash, 0xFF, sizeof flash); memcpy(flash, arr, na); memcpy(flash + 0x20000, app, nb); memcpy(sysmem + 0x1E800, uid, 12); muerto = 0; err[0] = 0; pv_mal_escrito = pv_escritos = pv_reinicios = 0; memset(pv_borrados, 0, sizeof pv_borrados);
}
/** Enchufar: la RAM no recuerda nada (el arranque lo nota y se reinicia él solo). */
void pv_enchufa(void) { u32 s = 0x9E3779B9; for (u32 i = 0; i < sizeof s4; i += 4) { s = s * 1664525 + 1013904223; memcpy(s4 + i, &s, 4); } memset(itcm, 0xC3, sizeof itcm); memset(dtcm, 0xA5, sizeof dtcm); memset(axi, 0x5A, sizeof axi); arranca(); }
/** Desenchufar en seco: lo que estaba en el búfer de escritura se pierde. */
void pv_corta(void) { wmask = 0; }
static int conectada(void) { return (P(OTG + 8) & 1) && !(P(OTG + 0x804) & 2) && !primask && (B(0xE000E108) >> 13 & 1); }
/** 1 cuando la panda se ha presentado al USB; -1 si se ha parado la prueba. */
int pv_espera(int ms) { for (int i = 0; i < ms * 2; i++) { corre(60000, 0); if (muerto) return -1; if (conectada()) { P(OTG + 0x14) |= 1u << 12; corre(20000, 0); return muerto ? -1 : 1; } } return 0; }
int pv_conectada(void) { return conectada(); }
void pv_corre(int us) { corre((u64)us * 120, 0); }
/** Una petición de control. Bytes contestados; -1: se ha reiniciado sin contestar; -2: no contesta. */
int pv_control(int tipo, int pet, int val, int idx, int largo, u8 *sal) {
  int re = pv_reinicios; u8 s[8] = { tipo, pet, val, val >> 8, idx, idx >> 8, largo, largo >> 8 };
  memcpy(fifo_rx, s, 8); frx = 0; frxn = 8; txlisto[0] = 0; rxst = 6u << 17 | 8 << 4; P(OTG + 0x14) |= 1u << 4;
  for (int i = 0; i < 200 && P(OTG + 0x14) & 1u << 4; i++) corre(1000, 0);
  P(OTG + 0xB08) |= 8; P(OTG + 0x818) |= 1u << 16; P(OTG + 0x14) |= 1u << 19;
  corre(400000000, 1);
  if (muerto || pv_reinicios != re) return -1; if (!txlisto[0]) return -2;
  corre(3000, 0); P(OTG + 0x14) &= ~(1u << 19 | 1u << 18); int n = txlen[0] < largo ? txlen[0] : largo; if (n > 256) n = 256; memcpy(sal, tx[0], n); return n;
}
/** Un paquete de hasta 64 bytes. 0 bien; -1 reinicio; -2 no lo acepta. */
int pv_sale(int ep, const u8 *d, int n) {
  if (n > 64 || !(P(OTG + 0xB00 + 0x20 * ep) & 1u << 31)) return -2; int re = pv_reinicios;
  memcpy(fifo_rx, d, n); frx = 0; frxn = n; rxst = 2u << 17 | n << 4 | ep; P(OTG + 0x14) |= 1u << 4;
  for (int i = 0; i < 2000 && P(OTG + 0x14) & 1u << 4; i++) corre(1000, 0);
  corre(4000, 0); P(OTG + 0xB08 + 0x20 * ep) |= 1; P(OTG + 0x14) |= 1u << 19; corre(4000, 0); P(OTG + 0x14) &= ~(1u << 19);
  return muerto || pv_reinicios != re ? -1 : 0;
}
/** Lectura del extremo 1: bytes; -2 si no contesta. */
int pv_entra(u8 *sal) { txlisto[1] = 0; P(OTG + 0x928) |= 1u << 4; P(OTG + 0x14) |= 1u << 18; corre(200000, 2); corre(2000, 0); P(OTG + 0x14) &= ~(1u << 18); if (!txlisto[1]) return -2; memcpy(sal, tx[1], 64); return txlen[1]; }
/** Una trama que llega por el cable (8 bytes). 0 bien; -1 si ese CAN está parado. */
int pv_can_mete(int bus, u32 dir, const u8 *d) {
  if (P(CAN[bus] + 0x18) & 1) return -1; if (cfl[bus] == 46) { pv_can_perdidos++; P(CAN[bus] + 0x50) |= 8; return 0; }
  u32 b = 0x4000AC00 + bus * 3384 + cput[bus] * 72; P(b) = dir << 18; P(b + 4) = 8u << 16; memcpy(per + (b + 8 - 0x40000000u), d, 8);
  cput[bus] = (cput[bus] + 1) % 46; cfl[bus]++; P(CAN[bus] + 0x50) |= 1; return 0;
}
/** La siguiente trama que ha salido al cable: bus | dirección << 8, o -1. */
int pv_can_saca(u8 *d) { if (salm == saln) return -1; int i = salm++ & 1023; memcpy(d, salen[i].d, 8); return salen[i].bus | (salen[i].h[0] >> 18 & 0x7FF) << 8; }
