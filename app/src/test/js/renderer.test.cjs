const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

const rendererSource = fs.readFileSync(
  path.join(__dirname, '../../main/assets/web/js/renderer.js'),
  'utf8'
);

function createRenderer(dpr, cssWidth, cssHeight, videoWidth, videoHeight, fitMode) {
  const context2d = { fillRect() {}, drawImage() {} };
  const canvas = {
    width: 0,
    height: 0,
    clientWidth: cssWidth,
    clientHeight: cssHeight,
    getContext: () => context2d,
    getBoundingClientRect: () => ({ width: cssWidth, height: cssHeight })
  };
  const sandbox = {
    window: { devicePixelRatio: dpr },
    performance: { now: () => 0 }
  };
  vm.runInNewContext(`${rendererSource}\nglobalThis.RendererUnderTest = CanvasRenderer;`, sandbox);
  const renderer = new sandbox.RendererUnderTest(canvas);
  renderer.videoWidth = videoWidth;
  renderer.videoHeight = videoHeight;
  renderer.setFitMode(fitMode);
  renderer.updateLayout();
  return renderer;
}

function closeTo(actual, expected) {
  assert.ok(Math.abs(actual - expected) < 1e-6, `${actual} != ${expected}`);
}

for (const fitMode of ['contain', 'cover']) {
  for (const [name, videoWidth, videoHeight, cssWidth, cssHeight] of [
    ['portrait source in landscape viewport', 1080, 2340, 1920, 1080],
    ['landscape source in portrait viewport', 2340, 1080, 1080, 1920],
    ['ultrawide source in 16:9 viewport', 3440, 1440, 1920, 1080]
  ]) {
    test(`${fitMode} maps touch coordinates for ${name} at high DPI`, () => {
      const renderer = createRenderer(2, cssWidth, cssHeight, videoWidth, videoHeight, fitMode);
      const sourceX = 0.37;
      const sourceY = 0.61;
      const backingX = renderer.renderX + sourceX * renderer.renderWidth;
      const backingY = renderer.renderY + sourceY * renderer.renderHeight;
      const cssX = backingX * cssWidth / renderer.canvas.width;
      const cssY = backingY * cssHeight / renderer.canvas.height;
      const mapped = renderer.canvasToVideo(cssX, cssY);
      closeTo(mapped.x, sourceX);
      closeTo(mapped.y, sourceY);
      assert.equal(renderer.canvas.width, cssWidth * 2);
      assert.equal(renderer.canvas.height, cssHeight * 2);
    });
  }
}
