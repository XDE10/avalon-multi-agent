/**
 * Forensic Audit Verification & Adversarial Stress Suite for Milestone 3 (M3)
 * Evaluated by Forensic Auditor
 */
const fs = require('fs');
const path = require('path');
const assert = require('assert');

console.log('================================================================');
console.log('STARTING FORENSIC AUDIT ADVERSARIAL STRESS SUITE (M3)');
console.log('================================================================');

const appJsPath = path.resolve(__dirname, '../game/web/app.js');
const heritageCssPath = path.resolve(__dirname, '../game/web/heritage.css');
const indexHtmlPath = path.resolve(__dirname, '../game/web/index.html');

const appJsCode = fs.readFileSync(appJsPath, 'utf8');
const heritageCssCode = fs.readFileSync(heritageCssPath, 'utf8');
const indexHtmlCode = fs.readFileSync(indexHtmlPath, 'utf8');

// 1. FORENSIC STATIC AUDIT: CHECK FOR PROHIBITED CHEAT PATTERNS
console.log('\n[FORENSIC CHECK 1] Static Scan for Prohibited Anti-Cheat Patterns');
{
  const prohibitedTokens = [
    '__MOCK_RESULT__',
    'return "PASS"',
    'return true; // bypass',
    'DUMMY_IMPLEMENTATION',
    'TODO_IMPLEMENT'
  ];
  for (const token of prohibitedTokens) {
    assert(!appJsCode.includes(token), `app.js must not contain cheat token: ${token}`);
  }
  console.log('  PASS: No cheat tokens or fabricated bypass flags detected in app.js');
}

// 2. EXTRACT CLASSES FROM APP.JS
const twMatch = appJsCode.match(/class TypewriterEngine \{[\s\S]*?\n\}/);
assert(twMatch, 'TypewriterEngine class definition found in app.js');
const TypewriterEngine = new Function(twMatch[0] + '; return TypewriterEngine;')();

// 3. ADVERSARIAL STRESS TEST: EXTREME INPUTS & FUZZING
console.log('\n[FORENSIC CHECK 2] Adversarial Stress Testing: Extreme Inputs');
{
  const engine = new TypewriterEngine();

  // Test 2.1: Empty and null inputs
  assert.deepStrictEqual(engine.tokenize(''), []);
  assert.deepStrictEqual(engine.tokenize(null), []);
  assert.deepStrictEqual(engine.tokenize(undefined), []);
  assert.strictEqual(engine.formatPlayerTags(''), '');
  assert.strictEqual(engine.formatPlayerTags(null), '');
  assert.strictEqual(engine.escapeHtml(''), '');
  assert.strictEqual(engine.escapeHtml(null), '');

  // Test 2.2: Extreme whitespace
  const wsTokens = engine.tokenize('   \n\t  ');
  assert(wsTokens.length > 0);
  assert.strictEqual(wsTokens.join(''), '   \n\t  ');

  // Test 2.3: Emoji and multibyte unicode characters
  const emojiStr = '👑亚瑟王⚔️与梅林🧙‍♂️在圆桌上讨论……！';
  const emojiTokens = engine.tokenize(emojiStr);
  assert.strictEqual(emojiTokens.join(''), emojiStr, 'Unicode and emoji must not be corrupted');

  // Test 2.4: 5000-character random input fuzz
  const alphabet = 'abcdefghijklmnopqrstuvwxyz0123456789 ，。！？……#1#2#3#4#5#6';
  let fuzzText = '';
  for (let i = 0; i < 5000; i++) {
    fuzzText += alphabet[Math.floor(Math.random() * alphabet.length)];
  }
  const fuzzedTokens = engine.tokenize(fuzzText);
  assert.strictEqual(fuzzedTokens.join(''), fuzzText, '5000-char fuzzed string tokenization must be 100% lossless');

  // Test 2.5: HTML Entity and XSS payload stress
  const xss = '<script src="evil.js">alert(1)</script>&lt;b&gt;bold&lt;/b&gt;';
  const escaped = engine.escapeHtml(xss);
  assert(!escaped.includes('<script>'), 'Raw script tags must be escaped');
  assert(escaped.includes('&lt;script'), 'Escaped tags must use HTML entities');

  console.log('  PASS: TypewriterEngine handles empty, unicode, fuzzed 5000-char, and XSS inputs safely');
}

// 4. BEHAVIORAL VERIFICATION: ASYNCHRONOUS STREAMING & TIMING
console.log('\n[FORENSIC CHECK 3] Behavioral Timing Verification & Fast-Forward Mechanics');
(async () => {
  const engine = new TypewriterEngine({ speed: 100 }); // High speed for deterministic async test

  let mockInner = '';
  let caretRemoved = false;
  const mockContentEl = {
    set innerHTML(val) { mockInner = val; },
    get innerHTML() { return mockInner; }
  };
  const mockCaretEl = {
    remove() { caretRemoved = true; }
  };
  const mockEl = {
    innerHTML: '',
    querySelector(sel) {
      if (sel === '.typewriter-content') return mockContentEl;
      if (sel === '.typewriter-caret') return mockCaretEl;
      return null;
    }
  };

  // 4.1 Test fast-forward mid-stream
  const streamPromise = engine.streamText(mockEl, '这是一个测试长句，包含许多文字，应该被快进！', { showCaret: true });
  assert(engine.activeSession !== null, 'activeSession must exist during streaming');

  const ffSuccess = engine.fastForward();
  assert.strictEqual(ffSuccess, true, 'fastForward() must return true');
  const result = await streamPromise;
  assert.strictEqual(result.completed, true);
  assert.strictEqual(result.fastForwarded, true);
  assert(mockInner.includes('这是一个测试长句'), 'Content must be fully rendered after fast-forward');
  assert.strictEqual(caretRemoved, true, 'Caret element must be removed on fast-forward');
  assert.strictEqual(engine.activeSession, null, 'activeSession must be reset');

  // 4.2 Test double fast-forward does not throw
  const ffSecond = engine.fastForward();
  assert.strictEqual(ffSecond, false, 'Second fastForward() on idle session must return false');

  // 4.3 Test abort
  let abortCompleted = false;
  const p2 = engine.streamText(mockEl, '第二句要被中断的话');
  engine.abort();
  const res2 = await p2;
  assert.strictEqual(res2.completed, false);
  assert.strictEqual(res2.aborted, true);
  assert.strictEqual(engine.activeSession, null);

  console.log('  PASS: Fast-forward, double fast-forward, and abort execute with 100% state precision');
})().then(async () => {
  // 5. FORENSIC VERIFICATION: SPEECH BUBBLE MANAGER COORDINATION & AUTOPLAY INTEGRATION
  console.log('\n[FORENSIC CHECK 4] SpeechBubbleManager Lifecycle & startAutoPlay Async Flow');

  // Verify startAutoPlay source structure
  const autoPlayRegex = /async function startAutoPlay\(\)\s*\{([\s\S]*?)\n\}/;
  const match = appJsCode.match(autoPlayRegex);
  assert(match, 'startAutoPlay implementation found');
  const body = match[1];

  // Verify that blind setTimeout 800 was eliminated
  assert(!body.includes('setTimeout(resolve,800)'), 'Old setTimeout 800ms blind wait must NOT exist');
  assert(!body.includes('setTimeout(resolve, 800)'), 'Old setTimeout 800ms blind wait must NOT exist');

  // Verify that SpeechBubbleManager.awaitCurrent() is awaited
  assert(body.includes('await SpeechBubbleManager.awaitCurrent()'), 'Must await SpeechBubbleManager.awaitCurrent()');
  const planner = appJsCode.match(/function automaticStep\(\)\s*\{[\s\S]*?\n\}/);
  assert(planner, 'automaticStep implementation found');
  const requests = [];
  let releaseBubble;
  const bubble = new Promise(resolve => { releaseBubble = resolve; });
  const player = new Function('SpeechBubbleManager', 'action', 'setTimeout',
    'let scheduledTurn=null, automaticError=false, phaseIntro=null, state=null, busy=false;\n' +
    planner[0] + '\n' + match[0] +
    '\nreturn {start: startAutoPlay, setState: next => { state=next; }, plan: automaticStep};'
  )(
    {awaitCurrent: () => bubble},
    async type => { requests.push(type); return true; },
    callback => callback()
  );
  const discussion = {phase: 'DISCUSSION', leader: 2, speakingRemaining: 3};
  player.setState(discussion);
  const stale = player.start();
  player.setState({...discussion, speakingRemaining: 2});
  const active = player.start();
  const duplicate = player.start();
  assert.deepStrictEqual(requests, [], 'Wait for the active bubble before requesting another turn');
  releaseBubble();
  await Promise.all([stale, active, duplicate]);
  assert.deepStrictEqual(requests, ['NEXT_SPEAKER'], 'Only the latest turn should request a speaker');

  for (const [state, expected] of [
    [{...discussion, humanTurn: true}, null],
    [{...discussion, leader: 1, awaitingProposal: true}, null],
    [{...discussion, leader: 1, speakingRemaining: 0}, null],
    [{...discussion, speakingRemaining: 0}, 'OPEN_VOTE'],
    [{phase: 'VOTE'}, null],
    [{phase: 'VOTE_REVEAL'}, 'CONTINUE'],
    [{phase: 'QUEST'}, null],
    [{phase: 'QUEST_REVEAL'}, 'CONTINUE'],
    [{phase: 'ASSASSINATE', selfRole: 'ASSASSIN', speakingRemaining: 0}, null],
    [{phase: 'ASSASSINATE', selfRole: 'SERVANT', speakingRemaining: 0}, 'CONTINUE']
  ]) {
    player.setState(state);
    assert.strictEqual(player.plan()?.[0] ?? null, expected);
  }

  console.log('  PASS: startAutoPlay correctly coordinates asynchronous speech streaming without blind 800ms wait');

  // 6. FORENSIC VERIFICATION: CSS ASSETS & INTEGRATION INTEGRITY
  console.log('\n[FORENSIC CHECK 5] CSS & HTML Visual Integration Rigor');

  // Verify heritage.css rules
  assert(heritageCssCode.includes('.table-speech-bubble'), 'heritage.css defines .table-speech-bubble');
  assert(heritageCssCode.includes('.speech-bubble-layer'), 'heritage.css defines .speech-bubble-layer');
  assert(heritageCssCode.includes('avalon-speaking-aura'), 'heritage.css defines avalon-speaking-aura');
  assert(heritageCssCode.includes('avalon-caret-blink'), 'heritage.css defines avalon-caret-blink');
  assert(heritageCssCode.includes('.table-speech-bubble.seat-5'), 'heritage.css defines seat-5 boundary offset');
  assert(heritageCssCode.includes('.table-speech-bubble.seat-6'), 'heritage.css defines seat-6 boundary offset');
  assert(heritageCssCode.includes('prefers-reduced-motion: reduce'), 'heritage.css defines prefers-reduced-motion');

  // Verify index.html structure
  assert(indexHtmlCode.includes('id="self-speech-bubble"'), 'index.html defines self-speech-bubble');
  assert(indexHtmlCode.includes('id="speech-bubble-layer"'), 'index.html defines speech-bubble-layer');
  assert(indexHtmlCode.includes('seat-marker'), 'index.html defines seat-marker');
  assert(indexHtmlCode.includes('seat-bubble'), 'index.html retains thinking dots .seat-bubble');

  console.log('  PASS: CSS and HTML assets satisfy all design, positioning, and accessibility specs');

  console.log('\n================================================================');
  console.log('ALL FORENSIC AUDIT CHECKS PASSED: VERDICT IS CLEAN');
  console.log('================================================================');
}).catch(err => {
  console.error('\nFORENSIC AUDIT FAILED WITH ERROR:', err);
  process.exit(1);
});
