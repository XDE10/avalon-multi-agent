'use strict';

// Canonical stationary book geometry (derived from royal-open-intro.png shell)
const CANON = {
  left: 0.146,
  spine: 0.556,
  right: 0.960,
  top0: 0.026,
  top1: 0.014,
  topArch: 0.020,
  bot0: 0.946,
  bot1: 0.922,
  botArch: 0.026
};

const NORM_W = 870;
const NORM_H = 460;
const BOOK_TEXTURE_SCALE = 2;
// Include the furthest lifted corner and the stationary paper edges.
const TURN_VIEW = { left: .125, top: -.085, width: .855, height: 1.04 };
const normalizedSpreadCache = new Map();
let baseShellPromise = null;
let baseShellImage = null;
let sharedGLState = null;

function getAssetName(imageOrUrl) {
  const raw = typeof imageOrUrl === 'string'
    ? imageOrUrl
    : (imageOrUrl?.dataset?.rawSrc || imageOrUrl?.currentSrc || imageOrUrl?.src || '');
  for (const key of Object.keys(BOOK_PAGES)) {
    if (raw.includes(key)) return key;
  }
  return 'royal-open-intro.png';
}

function ensureBaseShell() {
  if (baseShellImage) return Promise.resolve(baseShellImage);
  if (!baseShellPromise) {
    baseShellPromise = new Promise(resolve => {
      const img = new Image();
      img.src = '/assets/user-art/royal-open-intro.png';
      img.decode().then(() => {
        baseShellImage = img;
        resolve(img);
      }).catch(() => {
        baseShellImage = img;
        resolve(img);
      });
    });
  }
  return baseShellPromise;
}

function specTopY(spec, u) {
  const arch = Math.sin(Math.PI * Math.pow(Math.max(0, Math.min(1, u)), 0.72));
  return spec.top0 + (spec.top1 - spec.top0) * u - spec.topArch * arch;
}

function specBotY(spec, u) {
  const arch = Math.sin(Math.PI * Math.pow(Math.max(0, Math.min(1, u)), 0.72));
  return spec.bot0 + (spec.bot1 - spec.bot0) * u - spec.botArch * arch;
}

function traceCanonPaperClip(ctx, w, h, side = 0) {
  const steps = 48;
  ctx.beginPath();
  const traceSide = isRight => {
    const xEdge = isRight ? CANON.right : CANON.left;
    for (let i = 0; i <= steps; i++) {
      const u = i / steps;
      const x = (CANON.spine + (xEdge - CANON.spine) * u) * w;
      const y = specTopY(CANON, u) * h;
      if (i === 0) ctx.moveTo(x, y);
      else ctx.lineTo(x, y);
    }
    for (let i = steps; i >= 0; i--) {
      const u = i / steps;
      const x = (CANON.spine + (xEdge - CANON.spine) * u) * w;
      const y = specBotY(CANON, u) * h;
      ctx.lineTo(x, y);
    }
    ctx.closePath();
  };
  if (side <= 0) traceSide(false);
  if (side >= 0) traceSide(true);
}

function normalizeBookSpread(image) {
  const key = getAssetName(image);
  if (normalizedSpreadCache.has(key)) return normalizedSpreadCache.get(key);
  const shell = baseShellImage || image;
  const canvas = document.createElement('canvas');
  canvas.width = NORM_W * BOOK_TEXTURE_SCALE;
  canvas.height = NORM_H * BOOK_TEXTURE_SCALE;
  const ctx = canvas.getContext('2d');
  if (!ctx) return image;
  ctx.scale(BOOK_TEXTURE_SCALE, BOOK_TEXTURE_SCALE);
  ctx.imageSmoothingQuality = 'high';
  ctx.drawImage(shell, 0, 0, NORM_W, NORM_H);
  paintBookContents(ctx, image, key, NORM_W, NORM_H);

  ctx.save();
  traceCanonPaperClip(ctx, NORM_W, NORM_H, 0);
  ctx.clip();
  const spineX = CANON.spine * NORM_W;
  const gutterW = NORM_W * 0.024;
  const grad = ctx.createLinearGradient(spineX - gutterW, 0, spineX + gutterW, 0);
  grad.addColorStop(0, 'rgba(28, 16, 8, 0)');
  grad.addColorStop(0.38, 'rgba(28, 16, 8, 0.10)');
  grad.addColorStop(0.5, 'rgba(20, 11, 5, 0.20)');
  grad.addColorStop(0.62, 'rgba(28, 16, 8, 0.10)');
  grad.addColorStop(1, 'rgba(28, 16, 8, 0)');
  ctx.fillStyle = grad;
  ctx.fillRect(spineX - gutterW, 0, gutterW * 2, NORM_H);
  ctx.restore();

  if (baseShellImage || key === 'royal-open-intro.png') {
    normalizedSpreadCache.set(key, canvas);
  }
  return canvas;
}

function getOrCreateSurfaceCanvas(spread) {
  let surface = spread.querySelector('.royal-book-surface');
  if (!surface) {
    surface = document.createElement('canvas');
    surface.width = NORM_W * BOOK_TEXTURE_SCALE;
    surface.height = NORM_H * BOOK_TEXTURE_SCALE;
    surface.className = 'royal-book-surface';
    surface.setAttribute('aria-hidden', 'true');
    spread.append(surface);
  }
  return surface;
}

function syncBookSpread(spread, pageImage) {
  if (!spread || !pageImage) return;
  const surface = getOrCreateSurfaceCanvas(spread);
  const render = () => {
    if (!spread.isConnected) return;
    const norm = normalizeBookSpread(pageImage);
    const ctx = surface.getContext('2d');
    if (ctx && norm) {
      ctx.clearRect(0, 0, surface.width, surface.height);
      ctx.drawImage(norm, 0, 0, surface.width, surface.height);
    }
  };
  if (baseShellImage) {
    render();
  } else {
    ensureBaseShell().then(render);
  }
}

function initBookSpread(spread, pageImage, allUrls = []) {
  const key = getAssetName(pageImage);
  if (key === 'royal-open-intro.png' && pageImage.complete && pageImage.naturalWidth) {
    baseShellImage = pageImage;
  }
  Promise.all([ensureBaseShell(), pageImage.decode()]).then(() => {
    if (!spread.isConnected) return;
    syncBookSpread(spread, pageImage);
    for (const url of allUrls) {
      const img = new Image();
      img.src = url;
      img.decode().then(() => normalizeBookSpread(img)).catch(() => {});
    }
  }).catch(() => {});
}

function drawStationaryTurnBase(surfaceCanvas, currentNorm, nextNorm, forward) {
  const ctx = surfaceCanvas.getContext('2d');
  if (!ctx) return;
  const w = surfaceCanvas.width;
  const h = surfaceCanvas.height;
  const spinePx = Math.round(CANON.spine * w);
  ctx.clearRect(0, 0, w, h);
  if (forward) {
    ctx.drawImage(currentNorm, 0, 0, spinePx, h, 0, 0, spinePx, h);
    ctx.drawImage(nextNorm, spinePx, 0, w - spinePx, h, spinePx, 0, w - spinePx, h);
  } else {
    ctx.drawImage(nextNorm, 0, 0, spinePx, h, 0, 0, spinePx, h);
    ctx.drawImage(currentNorm, spinePx, 0, w - spinePx, h, spinePx, 0, w - spinePx, h);
  }
}

function bookSheet(progress, width, height, forward, columns, rows) {
  const ease = progress * progress * (3 - 2 * progress);
  const p = 0.22 * progress + 0.78 * ease;

  const spine = width * CANON.spine;
  const leftWidth = (CANON.spine - CANON.left) * width;
  const rightWidth = (CANON.right - CANON.spine) * width;
  const fromWidth = forward ? rightWidth : leftWidth;
  const toWidth = forward ? leftWidth : rightWidth;
  const direction = forward ? 1 : -1;
  const camera = width * 3.8;

  const alphaEnv = Math.pow(Math.max(0, 1 - p), 1.32) *
    Math.pow(Math.sin(Math.PI * Math.min(1, p / 0.94)), 0.45);
  const alphaBase = 0.35 * alphaEnv;

  const sheet = [];
  for (let row = 0; row <= rows; row++) {
    const v = row / rows;
    const yt0 = specTopY(CANON, 0) * height;
    const yb0 = specBotY(CANON, 0) * height;
    const y0 = yt0 + v * (yb0 - yt0);

    const points = [{
      x: spine,
      y: y0,
      z: 0,
      bend: 0,
      angle: 0,
      curv: 0
    }];

    let x = spine;
    let z = 0;
    let dyAccum = 0;
    let prevAngle = 0;

    for (let column = 1; column <= columns; column++) {
      const u = (column - 0.5) / columns;
      const uEnd = column / columns;

      const tau = 0.54 * Math.pow(1 - u, 1.08) + (0.06 + 0.18 * u) * Math.pow(1 - v, 1.15);
      const dur = Math.min(1 - tau, 0.34 - 0.11 * u);
      const rise = Math.max(0, Math.min(1, (p - tau) / Math.max(1e-4, dur)));
      const s = rise * rise * (3 - 2 * rise);
      const angle = Math.PI * s;

      const alpha = alphaBase * (0.35 + 0.65 * u) * (0.45 + 0.55 * v);
      const ca = Math.cos(alpha);
      const sa = Math.sin(alpha);

      const flipped = 0.5 * (1 - Math.cos(angle));
      const step = (fromWidth + (toWidth - fromWidth) * flipped) / columns;

      x += direction * step * (Math.cos(angle) * ca * ca + sa * sa);
      dyAccum -= step * (1 - Math.cos(angle)) * sa * ca;
      z += step * Math.sin(angle) * ca;

      const yt = specTopY(CANON, uEnd) * height;
      const yb = specBotY(CANON, uEnd) * height;
      const yBase = yt + v * (yb - yt) + dyAccum - z * 0.135;

      const perspective = camera / (camera - z);
      const px = spine + (x - spine) * perspective;
      const py = height * 0.26 + (yBase - height * 0.26) * perspective;
      const curv = Math.min(1, Math.abs(angle - prevAngle) * columns / (Math.PI * 2.4));
      prevAngle = angle;

      points.push({
        x: px,
        y: py,
        z,
        bend: Math.sin(angle),
        angle,
        curv
      });
    }
    sheet.push(points);
  }
  return sheet;
}

function getOrCreateSharedGL(width, height) {
  if (sharedGLState && !sharedGLState.gl.isContextLost()) {
    const { canvas, gl } = sharedGLState;
    if (canvas.width !== width || canvas.height !== height) {
      canvas.width = width;
      canvas.height = height;
    }
    gl.viewport(0, 0, width, height);
    return sharedGLState;
  }

  const canvas = document.createElement('canvas');
  canvas.width = width;
  canvas.height = height;
  canvas.className = 'royal-page-curl';
  canvas.setAttribute('aria-hidden', 'true');

  const gl = canvas.getContext('webgl', { alpha: true, antialias: false, stencil: false, depth: true });
  if (!gl) return null;

  const program = gl.createProgram();
  const shaderSources = [
    [gl.VERTEX_SHADER, `
      attribute vec3 position;
      attribute vec4 paper;
      uniform vec4 cXTop;
      uniform vec4 cBotArch;
      uniform vec4 nXTop;
      uniform vec4 nBotArch;
      varying mediump vec4 surface;
      varying mediump vec4 pageUV;
      varying mediump vec4 light;

      vec2 pageCoord(vec4 xTop, vec4 botArch, float arch) {
        float top = mix(xTop.z, xTop.w, paper.x) - botArch.z * arch;
        float bottom = mix(botArch.x, botArch.y, paper.x) - botArch.w * arch;
        return vec2(mix(xTop.x, xTop.y, paper.x), mix(top, bottom, paper.y));
      }

      void main() {
        surface = paper;
        pageUV = vec4(0.0);
        light = vec4(0.0);
        if (paper.w >= 0.0) {
          float arch = sin(3.14159265 * pow(paper.x, 0.72));
          pageUV = vec4(pageCoord(cXTop, cBotArch, arch), pageCoord(nXTop, nBotArch, arch));
          float angle = paper.z;
          float bend = max(0.0, sin(angle));
          float crease = exp(-pow((angle - 1.62) / 0.28, 2.0));
          float crest = exp(-pow((angle - 2.18) / 0.42, 2.0));
          light = vec4(bend * (0.22 + 0.14 * paper.w), crease * 0.22,
                       crest * 0.18 + bend * 0.06, bend);
        }
        gl_Position = vec4(position, 1.0);
      }`],
    [gl.FRAGMENT_SHADER, `
      precision mediump float;
      uniform sampler2D currentPage;
      uniform sampler2D nextPage;
      uniform bool forward;
      varying mediump vec4 surface;
      varying mediump vec4 pageUV;
      varying mediump vec4 light;

      void main() {
        if (surface.w < 0.0) {
          float edge = smoothstep(${CANON.left}, ${CANON.left + .012}, surface.x) *
                       (1.0 - smoothstep(${CANON.right - .012}, ${CANON.right}, surface.x)) *
                       smoothstep(0.02, 0.045, surface.y) * (1.0 - smoothstep(0.91, 0.94, surface.y));
          float falloff = 1.0 - surface.z;
          gl_FragColor = vec4(0.06, 0.03, 0.01, -surface.w * falloff * falloff * edge);
          return;
        }

        bool front = gl_FrontFacing != forward;
        vec4 ink = front ? texture2D(currentPage, pageUV.xy) : texture2D(nextPage, pageUV.zw);
        float edge = min(1.0 - surface.x, min(surface.y, 1.0 - surface.y));
        if (front) {
          ink.rgb = mix(ink.rgb, vec3(.15,.09,.04), light.x);
        } else {
          ink.rgb = mix(ink.rgb, vec3(1.0,.95,.82), light.z);
          ink.rgb = mix(ink.rgb, vec3(.18,.11,.05), light.y);
        }
        ink.rgb = mix(ink.rgb, vec3(.89,.78,.60), (1.0 - smoothstep(0.0, .008, edge)) * light.w * .5);
        gl_FragColor = ink;
      }`]
  ];
  for (const [type, source] of shaderSources) {
    const shader = gl.createShader(type);
    gl.shaderSource(shader, source);
    gl.compileShader(shader);
    if (!gl.getShaderParameter(shader, gl.COMPILE_STATUS)) return null;
    gl.attachShader(program, shader);
  }
  gl.linkProgram(program);
  if (!gl.getProgramParameter(program, gl.LINK_STATUS)) return null;
  gl.useProgram(program);

  const columns = 36, rows = 18;
  const strideFloats = 7;
  const sheetVertexCount = (columns + 1) * (rows + 1);
  const shadowRibbonVertexCount = 4 * (rows + 1);
  const vertices = new Float32Array((sheetVertexCount + shadowRibbonVertexCount) * strideFloats);

  const sheetIndices = [];
  for (let row = 0; row < rows; row++) {
    for (let column = 0; column < columns; column++) {
      const a = row * (columns + 1) + column;
      const b = a + 1, c = a + columns + 1, d = c + 1;
      sheetIndices.push(a, b, c, d, c, b);
    }
  }
  const shadowIndices = [];
  for (let ribbon = 0; ribbon < 2; ribbon++) {
    const base = sheetVertexCount + ribbon * 2 * (rows + 1);
    for (let row = 0; row < rows; row++) {
      const a = base + row * 2;
      const b = a + 1, c = a + 2, d = a + 3;
      shadowIndices.push(a, b, c, d, c, b);
    }
  }

  const allIndices = new Uint16Array(shadowIndices.length + sheetIndices.length);
  allIndices.set(shadowIndices, 0);
  allIndices.set(sheetIndices, shadowIndices.length);

  gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, gl.createBuffer());
  gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, allIndices, gl.STATIC_DRAW);
  gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer());

  const posLoc = gl.getAttribLocation(program, 'position');
  gl.enableVertexAttribArray(posLoc);
  gl.vertexAttribPointer(posLoc, 3, gl.FLOAT, false, strideFloats * 4, 0);

  const paperLoc = gl.getAttribLocation(program, 'paper');
  gl.enableVertexAttribArray(paperLoc);
  gl.vertexAttribPointer(paperLoc, 4, gl.FLOAT, false, strideFloats * 4, 12);

  const tex0 = gl.createTexture();
  const tex1 = gl.createTexture();
  for (const [slot, tex, uniform] of [[0, tex0, 'currentPage'], [1, tex1, 'nextPage']]) {
    gl.activeTexture(gl.TEXTURE0 + slot);
    gl.bindTexture(gl.TEXTURE_2D, tex);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
    gl.uniform1i(gl.getUniformLocation(program, uniform), slot);
  }

  gl.viewport(0, 0, width, height);

  sharedGLState = {
    canvas, gl, program, columns, rows, vertices,
    shadowCount: shadowIndices.length,
    sheetCount: sheetIndices.length,
    tex0, tex1,
    locs: {
      forward: gl.getUniformLocation(program, 'forward'),
      cXTop: gl.getUniformLocation(program, 'cXTop'),
      cBotArch: gl.getUniformLocation(program, 'cBotArch'),
      nXTop: gl.getUniformLocation(program, 'nXTop'),
      nBotArch: gl.getUniformLocation(program, 'nBotArch')
    },
    foldX: new Float32Array(rows + 1),
    foldY: new Float32Array(rows + 1),
    rowMaxZ: new Float32Array(rows + 1),
    flapStartX: new Float32Array(rows + 1),
    flapStartY: new Float32Array(rows + 1),
    flapEndX: new Float32Array(rows + 1),
    flapEndY: new Float32Array(rows + 1),
    flapAlpha: new Float32Array(rows + 1)
  };
  return sharedGLState;
}

function bookCurlGPU(width, height, scale, xMargin, yMargin, currentImg, nextImg, forward) {
  const cW = Math.ceil(width * TURN_VIEW.width * scale);
  const cH = Math.ceil(height * TURN_VIEW.height * scale);
  const state = getOrCreateSharedGL(cW, cH);
  if (!state) return null;

  const { gl, canvas, columns, rows, vertices, shadowCount, sheetCount, tex0, tex1, locs } = state;
  const cSpec = CANON;
  const nSpec = CANON;
  const cOut = forward ? cSpec.right : cSpec.left;
  const nOut = forward ? nSpec.left : nSpec.right;

  gl.uniform1i(locs.forward, Number(forward));
  gl.uniform4f(locs.cXTop, cSpec.spine, cOut, cSpec.top0, cSpec.top1);
  gl.uniform4f(locs.cBotArch, cSpec.bot0, cSpec.bot1, cSpec.topArch, cSpec.botArch);
  gl.uniform4f(locs.nXTop, nSpec.spine, nOut, nSpec.top0, nSpec.top1);
  gl.uniform4f(locs.nBotArch, nSpec.bot0, nSpec.bot1, nSpec.topArch, nSpec.botArch);

  gl.activeTexture(gl.TEXTURE0);
  gl.bindTexture(gl.TEXTURE_2D, tex0);
  gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, currentImg);

  gl.activeTexture(gl.TEXTURE1);
  gl.bindTexture(gl.TEXTURE_2D, tex1);
  gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, nextImg);

  return {
    canvas, columns, rows,
    dispose() {},
    draw(sheet, w, h, xM, yM, progress = 0.5) {
      const canvasWidth = w * TURN_VIEW.width;
      const canvasHeight = h * TURN_VIEW.height;
      const dir = forward ? 1 : -1;
      let offset = 0;
      let maxZ = 0;
      const { foldX, foldY, rowMaxZ, flapStartX, flapStartY, flapEndX, flapEndY, flapAlpha } = state;

      for (let row = 0; row <= rows; row++) {
        let bestFX = sheet[row][0].x;
        let bestFY = sheet[row][0].y;
        let rMaxZ = 0;
        let firstTurned = null;
        for (let column = 0; column <= columns; column++) {
          const point = sheet[row][column];
          if (point.z > rMaxZ) rMaxZ = point.z;
          if (forward ? (point.x >= bestFX) : (point.x <= bestFX)) {
            bestFX = point.x;
            bestFY = point.y;
          }
          if (!firstTurned && point.angle >= 1.35) {
            firstTurned = point;
          }
          vertices[offset++] = 2 * (point.x + xM) / canvasWidth - 1;
          vertices[offset++] = 1 - 2 * (point.y + yM) / canvasHeight;
          vertices[offset++] = -(point.z + 0.002 * w * (point.angle / Math.PI)) / w;
          vertices[offset++] = column / columns;
          vertices[offset++] = row / rows;
          vertices[offset++] = point.angle;
          vertices[offset++] = point.curv;
        }
        if (rMaxZ > maxZ) maxZ = rMaxZ;
        foldX[row] = bestFX;
        foldY[row] = bestFY;
        rowMaxZ[row] = rMaxZ;

        const tip = sheet[row][columns];
        if (firstTurned && tip.angle >= 1.35) {
          const span = Math.max(12, tip.z * 0.55 + rMaxZ * 0.38);
          flapStartX[row] = tip.x + dir * 8;
          flapStartY[row] = tip.y;
          flapEndX[row] = tip.x - dir * span;
          flapEndY[row] = tip.y + span * 0.14;
          flapAlpha[row] = Math.min(1, rMaxZ / (w * 0.085));
        } else {
          flapStartX[row] = bestFX;
          flapStartY[row] = bestFY;
          flapEndX[row] = bestFX;
          flapEndY[row] = bestFY;
          flapAlpha[row] = 0;
        }
      }

      const elevFactor = Math.min(1, maxZ / (w * 0.09));
      const endFade = Math.min(1, Math.pow(Math.max(0, 1 - progress), 0.75) * 2.5);

      for (let row = 0; row <= rows; row++) {
        const fx = foldX[row], fy = foldY[row], rz = rowMaxZ[row];
        const sw = Math.max(4, rz * 0.95 + 8);
        const aPeak = Math.max(0.001, 0.52 * elevFactor * Math.min(1, rz / 10));
        const x0 = fx - dir * 5, y0 = fy;
        const x1 = fx + dir * sw, y1 = fy + sw * 0.12;

        vertices[offset++] = 2 * (x0 + xM) / canvasWidth - 1;
        vertices[offset++] = 1 - 2 * (y0 + yM) / canvasHeight;
        vertices[offset++] = 0.5;
        vertices[offset++] = x0 / w;
        vertices[offset++] = y0 / h;
        vertices[offset++] = 0.0;
        vertices[offset++] = -aPeak;

        vertices[offset++] = 2 * (x1 + xM) / canvasWidth - 1;
        vertices[offset++] = 1 - 2 * (y1 + yM) / canvasHeight;
        vertices[offset++] = 0.5;
        vertices[offset++] = x1 / w;
        vertices[offset++] = y1 / h;
        vertices[offset++] = 1.0;
        vertices[offset++] = -aPeak;
      }

      for (let row = 0; row <= rows; row++) {
        const x0 = flapStartX[row], y0 = flapStartY[row];
        const x1 = flapEndX[row], y1 = flapEndY[row];
        const aPeak = Math.max(0.001, 0.36 * elevFactor * endFade * flapAlpha[row]);

        vertices[offset++] = 2 * (x0 + xM) / canvasWidth - 1;
        vertices[offset++] = 1 - 2 * (y0 + yM) / canvasHeight;
        vertices[offset++] = 0.5;
        vertices[offset++] = x0 / w;
        vertices[offset++] = y0 / h;
        vertices[offset++] = 0.0;
        vertices[offset++] = -aPeak;

        vertices[offset++] = 2 * (x1 + xM) / canvasWidth - 1;
        vertices[offset++] = 1 - 2 * (y1 + yM) / canvasHeight;
        vertices[offset++] = 0.5;
        vertices[offset++] = x1 / w;
        vertices[offset++] = y1 / h;
        vertices[offset++] = 1.0;
        vertices[offset++] = -aPeak;
      }

      gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);
      gl.bufferData(gl.ARRAY_BUFFER, vertices, gl.DYNAMIC_DRAW);

      gl.disable(gl.DEPTH_TEST);
      gl.enable(gl.BLEND);
      gl.blendFunc(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA);
      gl.drawElements(gl.TRIANGLES, shadowCount, gl.UNSIGNED_SHORT, 0);

      gl.disable(gl.BLEND);
      gl.enable(gl.DEPTH_TEST);
      gl.depthFunc(gl.LEQUAL);
      gl.drawElements(gl.TRIANGLES, sheetCount, gl.UNSIGNED_SHORT, shadowCount * 2);
    }
  };
}

// High-accuracy 2D mesh fallback for environments without WebGL
function bookCurl2D(canvas, current, next, forward, scale, xMargin, yMargin) {
  const ctx = canvas.getContext('2d');
  if (!ctx) return null;
  const columns = 16, rows = 8;
  const imgW = current.width || current.naturalWidth || NORM_W;
  const imgH = current.height || current.naturalHeight || NORM_H;

  const drawTriangle = (image, a, b, c, u0, v0, u1, v1, u2, v2, shadeRgba) => {
    ctx.save();
    ctx.beginPath();
    const cx = (a.x + b.x + c.x) / 3, cy = (a.y + b.y + c.y) / 3;
    for (const point of [a, b, c]) {
      const bleed = 0.65 / (Math.hypot(point.x - cx, point.y - cy) || 1);
      ctx.lineTo(point.x + (point.x - cx) * bleed, point.y + (point.y - cy) * bleed);
    }
    ctx.closePath();
    ctx.clip();

    const du1 = (u1 - u0) * imgW, dv1 = (v1 - v0) * imgH;
    const du2 = (u2 - u0) * imgW, dv2 = (v2 - v0) * imgH;
    const det = du1 * dv2 - du2 * dv1;
    if (Math.abs(det) > 1e-5) {
      const dx1 = b.x - a.x, dy1 = b.y - a.y;
      const dx2 = c.x - a.x, dy2 = c.y - a.y;
      const ma = (dx1 * dv2 - dx2 * dv1) / det;
      const mb = (dy1 * dv2 - dy2 * dv1) / det;
      const mc = (du1 * dx2 - du2 * dx1) / det;
      const md = (du1 * dy2 - du2 * dy1) / det;
      const me = a.x - ma * u0 * imgW - mc * v0 * imgH;
      const mf = a.y - mb * u0 * imgW - md * v0 * imgH;
      ctx.transform(ma, mb, mc, md, me, mf);
      ctx.drawImage(image, 0, 0);
    }
    if (shadeRgba) {
      ctx.setTransform(scale, 0, 0, scale, xMargin * scale, yMargin * scale);
      ctx.fillStyle = shadeRgba;
      ctx.fill();
    }
    ctx.restore();
  };

  ctx.setTransform(scale, 0, 0, scale, xMargin * scale, yMargin * scale);
  return {
    canvas, columns, rows,
    dispose() {},
    draw(sheet, width, height) {
      ctx.clearRect(-xMargin, -yMargin, width * TURN_VIEW.width, height * TURN_VIEW.height);
      const tiles = [];
      for (let row = 0; row < rows; row++) {
        for (let column = 0; column < columns; column++) {
          const a = sheet[row][column], b = sheet[row][column + 1];
          const c = sheet[row + 1][column], d = sheet[row + 1][column + 1];
          const avgAngle = 0.25 * (a.angle + b.angle + c.angle + d.angle);
          tiles.push({
            row, column, a, b, c, d,
            depth: (a.z + b.z + c.z + d.z) + 0.01 * avgAngle
          });
        }
      }
      tiles.sort((first, second) => first.depth - second.depth);
      for (const { row, column, a, b, c, d } of tiles) {
        const winding = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
        const front = (winding > 0) === forward;
        const image = front ? current : next;
        const outside = front === forward ? CANON.right : CANON.left;

        const ux0 = column / columns, ux1 = (column + 1) / columns;
        const vy0 = row / rows, vy1 = (row + 1) / rows;
        const u0 = CANON.spine + (outside - CANON.spine) * ux0;
        const u1 = CANON.spine + (outside - CANON.spine) * ux1;

        const yt0 = specTopY(CANON, ux0), yb0 = specBotY(CANON, ux0);
        const yt1 = specTopY(CANON, ux1), yb1 = specBotY(CANON, ux1);

        const va = yt0 + (yb0 - yt0) * vy0;
        const vb = yt1 + (yb1 - yt1) * vy0;
        const vc = yt0 + (yb0 - yt0) * vy1;
        const vd = yt1 + (yb1 - yt1) * vy1;

        const angle = 0.25 * (a.angle + b.angle + c.angle + d.angle);
        const curv = 0.25 * (a.curv + b.curv + c.curv + d.curv);
        const bend = Math.sin(angle);
        let shade = null;
        if (front && bend > 0.02) {
          const alpha = Math.min(0.42, Math.pow(bend, 1.15) * (0.32 + 0.20 * curv));
          shade = `rgba(38, 22, 10, ${alpha.toFixed(3)})`;
        } else if (!front && (bend > 0.02 || curv > 0.02)) {
          const crest = Math.exp(-Math.pow((angle - 2.18) / 0.42, 2)) * (0.45 + 0.55 * curv);
          const rollSh = Math.exp(-Math.pow((angle - 1.62) / 0.28, 2)) * (0.45 + 0.55 * curv);
          if (crest > rollSh) {
            shade = `rgba(255, 242, 208, ${(crest * 0.24).toFixed(3)})`;
          } else {
            shade = `rgba(42, 24, 11, ${(rollSh * 0.34).toFixed(3)})`;
          }
        }

        drawTriangle(image, a, b, c, u0, va, u1, vb, u0, vc, shade);
        drawTriangle(image, d, c, b, u1, vd, u0, vc, u1, vb, shade);
      }
    }
  };
}

function animateBookTurn(spread, current, next, direction) {
  const { width, height } = spread.getBoundingClientRect();
  if (!width || !height) return Promise.resolve();

  const currentNorm = normalizeBookSpread(current);
  const nextNorm = normalizeBookSpread(next);
  const surfaceCanvas = getOrCreateSurfaceCanvas(spread);

  const forward = direction > 0;
  const scale = Math.min(1.25, window.devicePixelRatio || 1);
  const xMargin = -width * TURN_VIEW.left, yMargin = -height * TURN_VIEW.top;

  let renderer = bookCurlGPU(width, height, scale, xMargin, yMargin, currentNorm, nextNorm, forward);
  if (!renderer) {
    const fallbackCanvas = document.createElement('canvas');
    fallbackCanvas.width = Math.ceil(width * TURN_VIEW.width * scale);
    fallbackCanvas.height = Math.ceil(height * TURN_VIEW.height * scale);
    fallbackCanvas.className = 'royal-page-curl';
    fallbackCanvas.setAttribute('aria-hidden', 'true');
    renderer = bookCurl2D(fallbackCanvas, currentNorm, nextNorm, forward, scale, xMargin, yMargin);
  }
  if (!renderer) return Promise.resolve();

  const { canvas } = renderer;
  canvas.style.left = TURN_VIEW.left * 100 + '%';
  canvas.style.top = TURN_VIEW.top * 100 + '%';
  canvas.style.width = TURN_VIEW.width * 100 + '%';
  canvas.style.height = TURN_VIEW.height * 100 + '%';
  drawStationaryTurnBase(surfaceCanvas, currentNorm, nextNorm, forward);
  const initialSheet = bookSheet(0, width, height, forward, renderer.columns, renderer.rows);
  renderer.draw(initialSheet, width, height, xMargin, yMargin, 0);
  canvas.dataset.progress = '0';
  spread.append(canvas);

  const duration = 880;
  return new Promise(resolve => {
    let start;
    const frame = now => {
      start ??= now;
      const progress = Math.min(1, Math.max(0, (now - start) / duration));
      if (progress >= 1 || !spread.isConnected || !spread.offsetWidth) {
        resolve(() => {
          syncBookSpread(spread, next);
          if (canvas.parentElement === spread) canvas.remove();
          renderer.dispose?.();
        });
        return;
      }
      const sheet = bookSheet(progress, width, height, forward, renderer.columns, renderer.rows);
      renderer.draw(sheet, width, height, xMargin, yMargin, progress);
      canvas.dataset.progress = String(progress);
      requestAnimationFrame(frame);
    };
    requestAnimationFrame(frame);
  });
}
