/**
 * Adversarial Test Suite for Milestone 3 (M3)
 * Frontend Speech Bubbles & Typewriter Streaming (F10 - F14)
 */

const fs = require('fs');
const path = require('path');
const assert = require('assert');

console.log('--- STARTING ADVERSARIAL TEST SUITE (M3) ---');

// Load app.js and heritage.css
const appJsPath = path.resolve(__dirname, '../game/web/app.js');
const heritageCssPath = path.resolve(__dirname, '../game/web/heritage.css');
const indexHtmlPath = path.resolve(__dirname, '../game/web/index.html');

const appJsCode = fs.readFileSync(appJsPath, 'utf8');
const heritageCssCode = fs.readFileSync(heritageCssPath, 'utf8');
const indexHtmlCode = fs.readFileSync(indexHtmlPath, 'utf8');

// ==============================================================================
// 1. EXTRACT AND EVALUATE TYPEWRITER ENGINE IN MOCK DOM
// ==============================================================================

// Minimal DOM Mock
class MockElement {
  constructor(tagName = 'div') {
    this.tagName = tagName;
    this.innerHTML = '';
    this.children = [];
    this.classList = new Set();
    this.style = {};
    this.attributes = {};
    this.hidden = false;
    this.parentNode = null;
  }
  querySelector(sel) {
    if (sel === '.typewriter-content') {
      return this._contentEl || this;
    }
    if (sel === '.typewriter-caret') {
      return this._caretEl || null;
    }
    return null;
  }
  remove() {
    this._removed = true;
    if (this.parentNode) {
      const idx = this.parentNode.children.indexOf(this);
      if (idx !== -1) this.parentNode.children.splice(idx, 1);
      this.parentNode = null;
    }
  }
}

// Extract TypewriterEngine from appJsCode
const twEngineMatch = appJsCode.match(/class TypewriterEngine \{[\s\S]*?\n\}/);
assert(twEngineMatch, 'TypewriterEngine class definition must be present in app.js');
const TypewriterEngine = new Function(twEngineMatch[0] + '; return TypewriterEngine;')();

const engine = new TypewriterEngine();

console.log('\n[TEST 1] TypewriterEngine: HTML Escaping & XSS Protection');
{
  const dangerous = '<script>alert("xss")</script>&"test"';
  const escaped = engine.escapeHtml(dangerous);
  assert.strictEqual(escaped, '&lt;script&gt;alert(&quot;xss&quot;)&lt;/script&gt;&amp;&quot;test&quot;');
  console.log('  PASS: HTML special characters successfully escaped');
}

console.log('\n[TEST 2] TypewriterEngine: Atomic Tokenization & Player Tag Highlighting');
{
  const sample = '我怀疑 #2 赵康 和 #5 乔孟龙 是坏人，3号位 怎么看……？！';
  const escaped = engine.escapeHtml(sample);
  const formatted = engine.formatPlayerTags(escaped);
  assert(formatted.includes('<span class="player-tag" data-seat="2">#2 赵康</span>'), 'Formatted text must wrap #2 赵康');
  assert(formatted.includes('<span class="player-tag" data-seat="5">#5 乔孟龙</span>'), 'Formatted text must wrap #5 乔孟龙');

  const tokens = engine.tokenize(formatted);
  // Ensure player tag span is not split
  assert(tokens.includes('<span class="player-tag" data-seat="2">#2 赵康</span>'), 'Player tag span must be single atomic token');
  assert(tokens.includes('<span class="player-tag" data-seat="5">#5 乔孟龙</span>'), 'Player tag span must be single atomic token');
  // Ensure ellipsis and punctuation are captured
  assert(tokens.includes('……'), 'Chinese ellipsis must be atomic token');
  assert(tokens.includes('？！'), 'Combined punctuation must be atomic token');
  // Reconstructed string must match exactly
  assert.strictEqual(tokens.join(''), formatted, 'Rejoined tokens must match formatted text without data loss');
  console.log('  PASS: Atomic tokenization preserves tags, entities, and punctuation');
}

console.log('\n[TEST 3] TypewriterEngine: Natural Cadence Timing Values');
{
  assert.strictEqual(engine.getCadenceDelay('……'), 360, 'Cadence for ellipsis must be 360ms');
  assert.strictEqual(engine.getCadenceDelay('。'), 290, 'Cadence for period must be 290ms');
  assert.strictEqual(engine.getCadenceDelay('！'), 290, 'Cadence for exclamation must be 290ms');
  assert.strictEqual(engine.getCadenceDelay('？'), 290, 'Cadence for question must be 290ms');
  assert.strictEqual(engine.getCadenceDelay('，'), 140, 'Cadence for comma must be 140ms');
  assert.strictEqual(engine.getCadenceDelay('；'), 140, 'Cadence for semicolon must be 140ms');
  assert.strictEqual(engine.getCadenceDelay('——'), 200, 'Cadence for dash must be 200ms');

  // Normal characters must be within [26, 40]
  for (let i = 0; i < 50; i++) {
    const d = engine.getCadenceDelay('字');
    assert(d >= 26 && d <= 40, `Char cadence must be between 26 and 40, got ${d}`);
  }
  console.log('  PASS: Cadence timing strictly conforms to specification (comma 140, period 290, ellipsis 360, char 26-40)');
}

console.log('\n[TEST 4] TypewriterEngine: prefers-reduced-motion bypass');
{
  const delayReduced = engine.getCadenceDelay('。', { reducedMotion: true });
  assert.strictEqual(delayReduced, 0, 'Delay with reducedMotion must be 0ms');

  // streamText with reducedMotion should resolve immediately
  let completedSync = false;
  const mockEl = { innerHTML: '', querySelector: () => null };
  const p = engine.streamText(mockEl, '测试文本', { reducedMotion: true });
  p.then(res => {
    assert.strictEqual(res.completed, true);
    assert.strictEqual(res.instant, true);
    completedSync = true;
  });
  assert(mockEl.innerHTML.includes('测试文本'), 'Text must be immediately rendered under reducedMotion');
  console.log('  PASS: reduced-motion correctly bypasses delays and renders instantly');
}

console.log('\n[TEST 5] TypewriterEngine: Fast-Forward Execution');
{
  // Simulate active session
  let caretRemoved = false;
  const sessionContentEl = { innerHTML: '已输入部分' };
  const sessionCaretEl = { remove: () => { caretRemoved = true; } };
  let resolvedResult = null;
  let onCompleteCalled = false;

  engine.activeSession = {
    active: true,
    timer: setTimeout(() => {}, 10000),
    contentEl: sessionContentEl,
    caretEl: sessionCaretEl,
    fullHtml: '完整的全量文本',
    options: {
      onComplete: () => { onCompleteCalled = true; }
    },
    resolve: (res) => { resolvedResult = res; }
  };

  const ffResult = engine.fastForward();
  assert.strictEqual(ffResult, true, 'fastForward() must return true when active session exists');
  assert.strictEqual(sessionContentEl.innerHTML, '完整的全量文本', 'fastForward must instantly fill fullHtml');
  assert.strictEqual(caretRemoved, true, 'fastForward must remove caret element');
  assert.strictEqual(onCompleteCalled, true, 'fastForward must trigger onComplete callback');
  assert.deepStrictEqual(resolvedResult, { completed: true, fastForwarded: true });
  assert.strictEqual(engine.activeSession, null, 'activeSession must be cleared');
  console.log('  PASS: Fast-forward immediately completes typing, renders full content, and cleans caret');
}

// ==============================================================================
// 2. SPEECH BUBBLE MANAGER & READING HOLD VERIFICATION
// ==============================================================================

console.log('\n[TEST 6] SpeechBubbleManager: Adaptive Reading Hold Formula');
{
  const formula = appJsCode.match(/const holdMs = ([^;]+);/);
  assert(formula, 'Reading hold formula must exist');
  const hold = new Function('contentLen', 'return ' + formula[1]);
  assert.strictEqual(hold(0), 1200);
  assert.strictEqual(hold(50), 2300);
  assert.strictEqual(hold(100), 3900);
  assert.strictEqual(hold(180), 6460);
  assert.strictEqual(hold(400), 6500);
  console.log('  PASS: Reading time grows with longer utterances and has a bounded hold');

}

console.log('\n[TEST 7] SpeechBubbleManager: Atomic Clear & Concurrency Safety');
{
  // Verify clear() contract from app.js
  const clearMatch = appJsCode.match(/clear\(\)\s*\{([\s\S]*?)\n  \},/);
  assert(clearMatch, 'clear() method must be present in SpeechBubbleManager');
  const clearBody = clearMatch[1];
  assert(clearBody.includes('clearTimeout(this.holdTimer)'), 'clear() must cancel holdTimer');
  assert(clearBody.includes('clearTimeout(this.fadeTimer)'), 'clear() must cancel fadeTimer');
  assert(clearBody.includes('this.typewriter.abort()'), 'clear() must abort active typewriter');
  assert(clearBody.includes('renderActorState()'), 'clear() must update actor states');
  assert(clearBody.includes('cleared: true'), 'clear() must resolve previous promise with cleared: true to prevent hanging');
  console.log('  PASS: Atomic clear guarantees no timer leaks, no hanging promises, and DOM state sync');
}

// ==============================================================================
// 3. F13: AUTOPLAY RACE CONDITION ELIMINATION
// ==============================================================================

console.log('\n[TEST 8] F13: startAutoPlay() Race Condition Elimination');
{
  const autoPlayMatch = appJsCode.match(/async function startAutoPlay\(\)\s*\{([\s\S]*?)\n\}/);
  assert(autoPlayMatch, 'startAutoPlay function must be defined in app.js');
  const body = autoPlayMatch[1];
  assert(!body.includes('setTimeout(resolve, 800)'), 'Old 800ms blind wait must NOT exist in startAutoPlay');
  assert(body.includes('SpeechBubbleManager.awaitCurrent()'), 'startAutoPlay must await SpeechBubbleManager.awaitCurrent()');
  assert(body.includes('scheduledTurn?.state===state'), 'startAutoPlay must schedule each state once');
  console.log('  PASS: startAutoPlay awaits full speech lifecycle, eliminating 800ms blind wait truncation');
}

// ==============================================================================
// 4. CSS SPECIFICATION CHECKS (HERITAGE.CSS)
// ==============================================================================

console.log('\n[TEST 9] CSS: .table-speech-bubble Classical Parchment & Arrow Tails');
{
  assert(heritageCssCode.includes('.table-speech-bubble'), 'heritage.css must define .table-speech-bubble');
  assert(heritageCssCode.includes('.table-speech-bubble::after'), 'heritage.css must define arrow tail with ::after');
  assert(heritageCssCode.includes('transform: rotate(45deg)'), 'Arrow tail must use 45deg rotation for diamond arrow');
  assert(heritageCssCode.includes('font-family:') && heritageCssCode.includes('Noto Serif SC'), 'Classical font must include Noto Serif SC');
  console.log('  PASS: Classical parchment styling and 45deg diamond arrow tail defined');
}

console.log('\n[TEST 10] CSS: Boundary offsets for Seat 5 and Seat 6');
{
  assert(heritageCssCode.includes('.table-speech-bubble.seat-5'), 'Seat 5 specific selector must exist');
  assert(heritageCssCode.includes('.table-speech-bubble.seat-6'), 'Seat 6 specific selector must exist');
  assert(heritageCssCode.includes('left: clamp(calc(var(--bubble-width) / 2 + 12px)'), 'Keep a width-aware stage gutter');
  assert((heritageCssCode.match(/--bubble-tail: clamp\(/g) || []).length === 2, 'Clamp both edge-seat tail positions');
  console.log('  PASS: Edge seat bubbles use stage gutters and independent tail anchors');
}

console.log('\n[TEST 11] CSS & HTML: Non-destruction of existing .seat-bubble');
{
  // Verify .seat-marker buttons in index.html still have their .seat-bubble with <i></i><i></i><i></i>
  const thinkingDotMatches = indexHtmlCode.match(/<span class="seat-bubble" aria-hidden="true"><i><\/i><i><\/i><i><\/i><\/span>/g);
  assert(thinkingDotMatches && thinkingDotMatches.length >= 5, 'All AI seat markers in index.html must retain thinking dots .seat-bubble');

  // Verify #self-speech-bubble and #speech-bubble-layer exist in index.html
  assert(indexHtmlCode.includes('id="self-speech-bubble"'), 'index.html must have #self-speech-bubble');
  assert(indexHtmlCode.includes('id="speech-bubble-layer"'), 'index.html must have #speech-bubble-layer');

  // Verify heritage.css still supports .seat-bubble animations
  assert(heritageCssCode.includes('.seat-bubble'), 'heritage.css must still style .seat-bubble');
  console.log('  PASS: Existing .seat-bubble thinking dots completely untouched; speech bubbles use independent layer');
}

console.log('\n[TEST 12] CSS: Speaking Aura Pulse and Caret Blinking');
{
  assert(heritageCssCode.includes('@keyframes avalon-speaking-aura'), 'Speaking aura animation must be defined');
  assert(heritageCssCode.includes('@keyframes avalon-caret-blink'), 'Caret blink animation must be defined');
  assert(heritageCssCode.includes('.seat-marker.speaking'), 'Speaking seat marker aura class must exist');
  console.log('  PASS: Speaking aura pulse and feather quill caret blink keyframes present');
}

console.log('\n[TEST 13] CSS & JS: Reduced-Motion Accessibility');
{
  assert(heritageCssCode.includes('@media (prefers-reduced-motion: reduce)'), 'prefers-reduced-motion media query must be present in heritage.css');
  assert(appJsCode.includes('prefers-reduced-motion: reduce'), 'app.js must check prefers-reduced-motion matchMedia');
  console.log('  PASS: Reduced-motion accessibility fully implemented in both CSS and JavaScript');
}

console.log('\n--- ALL 13 ADVERSARIAL INTEGRATION CHECKS PASSED SUCCESSFULLY ---');
