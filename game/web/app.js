'use strict';
const $=s=>document.querySelector(s);
const $$=s=>[...document.querySelectorAll(s)];
const CLASSIC_CARDS=new URLSearchParams(location.search).get('cards')==='original';
const MOON_YES=CLASSIC_CARDS?'/assets/avalon-tokens/vote-approve-moon.webp':'/assets/user-art/moon-approve.png';
const VOTE_CARD_YES=CLASSIC_CARDS?'/assets/avalon-tokens/card-vote-approve.webp':'/assets/cardcraft/vote-approve.webp';
const VOTE_CARD_NO=CLASSIC_CARDS?'/assets/avalon-tokens/card-vote-reject.webp':'/assets/cardcraft/vote-reject.webp';
const QUEST_CARD_YES=CLASSIC_CARDS?'/assets/avalon-tokens/card-quest-success.webp':'/assets/user-art/grail-success.png';
const QUEST_CARD_NO=CLASSIC_CARDS?'/assets/avalon-tokens/card-quest-fail.webp':'/assets/user-art/grail-fail.png';
const MOON_NO=CLASSIC_CARDS?'/assets/avalon-tokens/vote-reject-moon.webp':'/assets/user-art/moon-reject.png';
const GRAIL_GOOD=CLASSIC_CARDS?'/assets/avalon-tokens/quest-success-grail.webp':'/assets/user-art/grail-success.png';
const GRAIL_EVIL=CLASSIC_CARDS?'/assets/avalon-tokens/quest-fail-grail.webp':'/assets/user-art/grail-fail.png';
const STAR_GOOD='/assets/avalon-tokens/quest-result-success-star.webp';
const STAR_EVIL='/assets/avalon-tokens/quest-result-fail-star.webp';
const STAR_IDLE='/assets/avalon-tokens/quest-result-success-star.webp';
const CARD_BACK=CLASSIC_CARDS?'/assets/role-cards/card-back-crest.webp':'/assets/user-art/identity-back-tree.png';
const phaseNames={LOBBY:'准备入席',DRAW:'命运抽牌',INTEL:'密函揭示',DISCUSSION:'圆桌议事',VOTE:'公投',VOTE_REVEAL:'公投揭晓',QUEST:'圣杯任务',QUEST_REVEAL:'任务揭晓',ASSASSINATE:'刺客抉择',FINISHED:'终局'};
let privacyHidden=true;
let currentPhaseKey="", speechDraft="", speechFoldOpen=false, pickListOpen=false;
let pendingSpeakerId=0, speechCueSeat=0, speechCueTimer=null, questChoice=null, assassinTarget=0;

let reasonDraft='';
let autoPlayRun=0;
// Like a real table: AI turns flow on their own and stop when it is your turn.
let autoAdvance=(()=>{try{return localStorage.getItem('avalon.autoAdvance')!=='0';}catch{return true;}})();
let state=null,busy=false,selected=new Set(),toastId=null,activeModal='',lastModalPhase='',fullLog=false,autoSpeaking=false,voteChoice=null,logFilter="ALL";
function node(tag,props={},children=[]){
  const e=document.createElement(tag);
  for(const [k,v] of Object.entries(props)){
    if(k==='class')e.className=v;
    else if(k==='text')e.textContent=String(v);
    else if(k==='src')e.src=v;
    else if(k==='alt')e.alt=v;
    else if(k==='disabled')e.disabled=Boolean(v);
    else if(k.startsWith('data-'))e.setAttribute(k,v);
  }
  for(const c of children)e.append(c instanceof Node?c:document.createTextNode(String(c)));
  return e;
}
function para(s,cls=''){return node('p',{class:cls,text:s});}
function heading(s){return node('h2',{text:s});}
function appendButton(parent,label,action,opts={}){
  const b=node('button',{class:'btn '+(opts.class||''),text:label,disabled:busy||Boolean(opts.disabled)});
  b.type='button';if(opts.disabled)b.dataset.lock='true';b.addEventListener('click',action);parent.append(b);return b;
}
function asset(src,alt,cls=''){return node('img',{src,alt,class:cls});}
function notice(msg){
  const e=$('#toast');e.textContent=msg;e.classList.add('show');clearTimeout(toastId);
  toastId=setTimeout(()=>e.classList.remove('show'),3400);
}

/**
 * TypewriterEngine - High-fidelity streaming typewriter engine (F11, F14)
 * Supports atomic player tags, cadence pauses, decoupled blinking caret, fast-forward, and reduced-motion bypass.
 */
class TypewriterEngine {
  constructor(options = {}) {
    this.activeSession = null;
    this.defaultSpeed = options.speed || 1.0;
  }

  isReducedMotion() {
    if (typeof window === 'undefined' || !window.matchMedia) return false;
    try {
      return window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    } catch {
      return false;
    }
  }

  escapeHtml(str) {
    if (!str) return '';
    return str.replace(/&/g, '&amp;')
              .replace(/</g, '&lt;')
              .replace(/>/g, '&gt;')
              .replace(/"/g, '&quot;');
  }

  formatPlayerTags(text) {
    if (!text) return '';
    if (/<span\b/i.test(text)) return text;
    return text.replace(/(#([1-6])(?:\s*(?:张仁祥|赵康|赵晨兴|秦鉴|乔孟龙|朱泰宇))?)/g, (match, full, seat) => {
      return `<span class="player-tag" data-seat="${seat}">${full}</span>`;
    });
  }

  tokenize(text) {
    if (!text) return [];
    const regex = /<span\b[^>]*>.*?<\/span>|<[^>]+>|&[a-zA-Z0-9#]+;|#[1-6](?:\s*(?:张仁祥|赵康|赵晨兴|秦鉴|乔孟龙|朱泰宇))?|[1-6]号(?:位)?|#\d+|……|\.{3,}|…|[，、；;：:]|[。.]|[！？!?]+|[———–]+|[a-zA-Z0-9_]+|\s+|[\s\S]/gu;
    return text.match(regex) || [];
  }

  getCadenceDelay(token, options = {}) {
    if (options.reducedMotion || this.isReducedMotion()) return 0;
    const speed = (options.speedMultiplier || 1.0) * this.defaultSpeed;

    if (/^……|^\.{3,}|^…/.test(token)) return Math.round(360 / speed);
    if (/^[。.]/.test(token)) return Math.round(290 / speed);
    if (/^[！？!?]/.test(token)) return Math.round(290 / speed);
    if (/^[，、；;：:]/.test(token)) return Math.round(140 / speed);
    if (/^[———–]/.test(token)) return Math.round(200 / speed);
    if (/^<[^>]+>/.test(token)) return Math.round(10 / speed);
    if (/^\s+$/.test(token)) return Math.round(12 / speed);
    if (/^#[1-6]|^[1-6]号/.test(token)) return Math.round(35 / speed);
    const base = 26 + Math.floor(Math.random() * 15);
    return Math.round(base / speed);
  }

  abort() {
    if (this.activeSession) {
      const session = this.activeSession;
      if (session.timer) clearTimeout(session.timer);
      session.active = false;
      if (session.caretEl) session.caretEl.remove();
      session.resolve({ completed: false, aborted: true });
      this.activeSession = null;
    }
  }

  fastForward() {
    if (this.activeSession && this.activeSession.active) {
      const session = this.activeSession;
      if (session.timer) clearTimeout(session.timer);
      session.active = false;
      session.contentEl.innerHTML = session.fullHtml;
      if (session.caretEl) session.caretEl.remove();
      session.resolve({ completed: true, fastForwarded: true });
      if (session.options.onComplete) session.options.onComplete();
      this.activeSession = null;
      return true;
    }
    return false;
  }

  streamText(element, text, options = {}) {
    this.abort();

    const escaped = options.raw ? text : this.escapeHtml(text);
    const formatted = options.highlightTags !== false ? this.formatPlayerTags(escaped) : escaped;
    const tokens = this.tokenize(formatted);
    const reducedMotion = options.reducedMotion !== undefined ? options.reducedMotion : this.isReducedMotion();

    if (reducedMotion || options.instant) {
      element.innerHTML = `<span class="typewriter-content">${formatted}</span>`;
      if (options.onComplete) options.onComplete();
      return Promise.resolve({ completed: true, fastForwarded: false, instant: true });
    }

    return new Promise(resolve => {
      const showCaret = options.showCaret !== false;
      element.innerHTML = '<span class="typewriter-content"></span>' + (showCaret ? '<span class="typewriter-caret" aria-hidden="true"></span>' : '');
      const contentEl = element.querySelector('.typewriter-content') || element;
      const caretEl = showCaret ? element.querySelector('.typewriter-caret') : null;

      const session = {
        element,
        contentEl,
        caretEl,
        tokens,
        fullHtml: formatted,
        index: 0,
        accumulated: '',
        timer: null,
        active: true,
        resolve,
        options
      };
      this.activeSession = session;

      const step = () => {
        if (!session.active) return;

        if (session.index >= session.tokens.length) {
          contentEl.innerHTML = session.accumulated;
          if (caretEl && !options.keepCaret) caretEl.remove();
          session.active = false;
          this.activeSession = null;
          if (options.onComplete) options.onComplete();
          resolve({ completed: true, fastForwarded: false });
          return;
        }

        const token = session.tokens[session.index++];
        session.accumulated += token;
        contentEl.innerHTML = session.accumulated;

        if (options.onChar) options.onChar(token, session.index);

        const delay = this.getCadenceDelay(token, options);
        session.timer = setTimeout(step, delay);
      };

      step();
    });
  }
}

/**
 * SpeechBubbleManager - Round Table Speech Bubble Lifecycle Manager (F10, F12, F13, F14)
 * Coordinates mounting over seats, speaking aura pulses, typewriter streaming, adaptive hold, and fadeout.
 */
const SpeechBubbleManager = {
  activeBubble: null,
  activeSeat: 0,
  holdTimer: null,
  fadeTimer: null,
  currentPromise: null,
  currentResolver: null,
  isTyping: false,
  typewriter: new TypewriterEngine(),

  showSpeech(seat, text, options = {}) {
    this.clear();
    const stage = $('#stage');
    if (!stage) return Promise.resolve({ skipped: true });

    const seatNum = Number(seat);
    const isHuman = seatNum === 1;

    let bubble;
    if (isHuman) {
      bubble = $('#self-speech-bubble');
      if (!bubble) {
        bubble = node('div', { id: 'self-speech-bubble', class: 'table-speech-bubble seat-1', 'data-seat': '1', role: 'status', 'aria-live': 'polite' });
        const layer = $('#speech-bubble-layer') || stage;
        layer.append(bubble);
      }
      bubble.hidden = false;
      bubble.className = 'table-speech-bubble seat-1 typing';
    } else {
      const layer = $('#speech-bubble-layer') || stage;
      bubble = node('div', {
        class: `table-speech-bubble seat-${seatNum} typing`,
        'data-seat': String(seatNum),
        role: 'status',
        'aria-live': 'polite'
      });
      layer.append(bubble);
    }

    const textEl = node('div', { class: 'speech-bubble-inner' });
    bubble.replaceChildren(textEl);

    // Make visible
    bubble.classList.remove('fade-out');
    bubble.classList.add('visible');

    // Activate speaking aura on seat marker
    this.activeBubble = bubble;
    this.activeSeat = seatNum;
    this.isTyping = true;
    speechCueSeat = seatNum;
    renderActorState();

    // Click handler for fast-forward
    bubble.onclick = (e) => {
      e.stopPropagation();
      this.fastForward();
    };

    this.currentPromise = new Promise(resolve => {
      this.currentResolver = resolve;

      this.typewriter.streamText(textEl, text, {
        ...options,
        onComplete: () => {
          this.isTyping = false;
          if (this.activeBubble) this.activeBubble.classList.remove('typing');
          const contentLen = (text || '').length;
          const holdMs = Math.min(3800, Math.max(1400, 1200 + contentLen * 16));
          this.holdTimer = setTimeout(() => {
            this.holdTimer = null;
            this.fadeOut();
          }, holdMs);
        }
      });
    });

    return this.currentPromise;
  },

  show(seat, text, options = {}) {
    return this.showSpeech(seat, text, options);
  },

  fastForward() {
    if (this.isTyping) {
      this.typewriter.fastForward();
    } else if (this.holdTimer) {
      clearTimeout(this.holdTimer);
      this.holdTimer = null;
      this.fadeOut();
    }
  },

  fadeOut() {
    if (this.fadeTimer) {
      clearTimeout(this.fadeTimer);
      this.fadeTimer = null;
    }
    const b = this.activeBubble;
    if (b) {
      b.classList.remove('visible', 'typing');
      b.classList.add('fade-out');
      const isReduced = this.typewriter.isReducedMotion();
      const fadeDuration = isReduced ? 0 : 250;
      this.fadeTimer = setTimeout(() => {
        this.fadeTimer = null;
        if (b.id === 'self-speech-bubble') {
          b.hidden = true;
          b.classList.remove('fade-out');
          b.replaceChildren();
        } else if (b.parentNode) {
          b.remove();
        }
        if (this.activeBubble === b) {
          this.activeBubble = null;
          this.activeSeat = 0;
        }
        speechCueSeat = 0;
        renderActorState();
        if (this.currentResolver) {
          const res = this.currentResolver;
          this.currentResolver = null;
          this.currentPromise = null;
          res({ completed: true });
        }
      }, fadeDuration);
    } else {
      speechCueSeat = 0;
      renderActorState();
      if (this.currentResolver) {
        const res = this.currentResolver;
        this.currentResolver = null;
        this.currentPromise = null;
        res({ completed: true });
      }
    }
  },

  clear() {
    if (this.holdTimer) {
      clearTimeout(this.holdTimer);
      this.holdTimer = null;
    }
    if (this.fadeTimer) {
      clearTimeout(this.fadeTimer);
      this.fadeTimer = null;
    }
    this.typewriter.abort();
    this.isTyping = false;
    if (this.activeBubble) {
      const b = this.activeBubble;
      if (b.id === 'self-speech-bubble') {
        b.hidden = true;
        b.classList.remove('visible', 'fade-out', 'typing');
        b.replaceChildren();
      } else if (b.parentNode) {
        b.remove();
      }
      this.activeBubble = null;
    }
    this.activeSeat = 0;
    speechCueSeat = 0;
    renderActorState();
    if (this.currentResolver) {
      const res = this.currentResolver;
      this.currentResolver = null;
      this.currentPromise = null;
      res({ completed: false, cleared: true });
    }
  },

  awaitCurrent() {
    return this.currentPromise || Promise.resolve({ idle: true });
  },

  isBusy() {
    return Boolean(this.activeBubble || this.isTyping || this.holdTimer);
  }
};

function humanCanPick(){
  return state?.phase==='DISCUSSION'&&state.leader===1&&(state.awaitingProposal||state.speakingStage==='DONE');
}
function speechMax(){return Number(state?.speechMaxChars||70);}
function getPlayer(id){return state?.players?.find(p=>p.seat===id)||{name:`${id}号`,seat:id};}
async function reload(){
  try{let r=await fetch('/api/state',{cache:'no-store'});if(!r.ok)throw new Error('服务器未响应');state=await r.json();render();maybeAutoPlay();}
  catch(err){notice('无法连接 Java 游戏服务：'+err.message);}
}
async function action(type,data={}){
  if(busy)return false;
  busy=true;
  if(type==='NEXT_SPEAKER'||type==='CONTINUE'&&state?.phase==='ASSASSINATE') {
    pendingSpeakerId=(type==='CONTINUE'&&Number(state?.speakingRemaining||0)===0)?Number(state?.assassinSeat||0):Number(state?.nextSpeaker||0);
    speechCueSeat=0;
    SpeechBubbleManager.clear();
    renderActorState();
    // Let the browser paint the thinking bubbles before an LLM request begins.
    await new Promise(resolve=>requestAnimationFrame(resolve));
  }
  try {
    const payload=new URLSearchParams({action:type,...data});
    const response=await fetch('/api/action',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:payload});
    if(!response.ok)throw new Error('HTTP '+response.status);
    const result=await response.json();
    if(!result.ok){notice(result.error||'操作未成功');return false;}
    state=result.state;
    // The completed speaker must never continue to override the NEXT turn label.
    if(type==='NEXT_SPEAKER'){
      pendingSpeakerId=0;
      clearTimeout(speechCueTimer);
      const speakerId=Number(state?.lastSpeaker||0);
      const lastMsg=state?.messages?.[state.messages.length-1];
      if(speakerId && lastMsg && lastMsg.seat===speakerId){
        SpeechBubbleManager.showSpeech(speakerId, lastMsg.text);
      }
    }
    // Draw and reveal identity should open their new modal even if old one was open.
    if(type==='START'||type==='DRAW'||type==='RESTART'){
      lastModalPhase='';voteChoice=null;autoSpeaking=false;privacyHidden=type!=='DRAW';
      SpeechBubbleManager.clear();speechCueSeat=0;pendingSpeakerId=0;
    }
    if(type==='VOTE')voteChoice=null;
    if(type==='MISSION')questChoice=null;
    if(type==='ASSASSINATE')assassinTarget=0;
    if(type==='CONTINUE')closeModal();
    if(type==='SAY'||type==='PASS'){speechDraft='';speechFoldOpen=false;}
    if(type==='SAY'){
      const lastMsg=state?.messages?.[state.messages.length-1];
      if(lastMsg && lastMsg.seat===1){
        SpeechBubbleManager.showSpeech(1, lastMsg.text);
      }
    }
    if(type==='OPEN_VOTE')reasonDraft='';
    render();
    if(type!=='NEXT_SPEAKER')maybeAutoPlay();
    return true;
  } catch(err){notice('请求失败：'+err.message);return false;}
  finally{busy=false;pendingSpeakerId=0;renderActorState();renderButtonsEnabled();}
}
function aiTurnPending(){
  return ['DISCUSSION','ASSASSINATE'].includes(state?.phase)&&Number(state.speakingRemaining)>0
    &&!state.humanTurn&&!state.awaitingProposal;
}
function maybeAutoPlay(){
  if(!autoAdvance||autoSpeaking||!aiTurnPending())return;
  setTimeout(()=>{if(autoAdvance&&!busy&&!autoSpeaking&&aiTurnPending())startAutoPlay();},700);
}
function setAutoAdvance(on){
  autoAdvance=on;try{localStorage.setItem('avalon.autoAdvance',on?'1':'0');}catch{}
  if(!on)autoSpeaking=false;
  render();if(on)maybeAutoPlay();
}
async function playSequentially(){
  if(autoSpeaking){autoSpeaking=false;render();return;}
  await startAutoPlay();
}
async function startAutoPlay(){
  if(autoSpeaking||busy||!aiTurnPending())return;
  const run=++autoPlayRun;
  const isCurrent=()=>autoSpeaking&&autoPlayRun===run;
  autoSpeaking=true;render();
  if(SpeechBubbleManager.isBusy()){
    await SpeechBubbleManager.awaitCurrent();
  }
  while(isCurrent()&&aiTurnPending()){
    if(!(await action('NEXT_SPEAKER'))||!isCurrent())break;
    await SpeechBubbleManager.awaitCurrent();
    if(!isCurrent())break;
    await new Promise(resolve=>setTimeout(resolve,250));
  }
  if(autoPlayRun===run){autoSpeaking=false;render();}
}
function renderActorState(){
  const discussion=['DISCUSSION','ASSASSINATE'].includes(state?.phase);
  for(const marker of $$('.seat-marker')){
    const id=Number(marker.dataset.seat);
    const isThinking=discussion && id===pendingSpeakerId;
    const isSpeaking=discussion && !pendingSpeakerId && id===speechCueSeat;
    const isOnDeck=discussion && !pendingSpeakerId && !speechCueSeat && id===Number(state?.nextSpeaker||0);
    marker.classList.toggle('thinking',isThinking);
    marker.classList.toggle('speaking',isSpeaking);
    marker.classList.toggle('on-deck',isOnDeck);
    const p=getPlayer(id);
    marker.setAttribute('aria-label',p.name+(isThinking?'，正在思考':isSpeaking?'，正在发言':isOnDeck?'，下一位发言':'')+(p.personaTitle?'，'+p.personaTitle:''));
  }
  const announcer=$('#turn-announcer');
  if(announcer){
    announcer.textContent=pendingSpeakerId?getPlayer(pendingSpeakerId).name+'正在思考':'';
  }
  const line=$('.turn-progress .turn-text');
  if(line){
    if(pendingSpeakerId)line.textContent=getPlayer(pendingSpeakerId).name+'正在思考…';
    else if(discussion&&Number(state.speakingRemaining)>0&&!state.humanTurn)
      line.textContent=`下一位：${getPlayer(state.nextSpeaker).name} · 剩余 ${state.speakingRemaining} 人`;
  }
  // Expose one reliable status for screen readers and visual QA.
  document.body.dataset.actorState=pendingSpeakerId?'thinking':speechCueSeat?'speaking':'idle';
}
function renderButtonsEnabled(){
  $$('#action-panel button, #modal-body button').forEach(b=>{if(!b.dataset.lock)b.disabled=false;});
}
function showModal(type,title,body,eyebrow='THE ROUND TABLE',dismissible=false){
  activeModal=type;
  $('#modal-eyebrow').textContent=eyebrow;
  $('#modal-title').textContent=title;
  $('#modal-body').replaceChildren(body);
  $('#overlay').hidden=false;
  $('#modal-close').hidden=!dismissible;
}
function closeModal(){activeModal='';$('#overlay').hidden=true;}
function renderDraw(){
  let content=node('div');
  content.append(para('六张背面的身份牌中，只有一张属于你。其他五张将自动交给圆桌上的 AI。'));
  let grid=node('div',{class:'card-picker'});
  for(let i=0;i<6;i++){
    const b=node('button',{class:'draw-card'});b.type='button';
    b.setAttribute('aria-label',`抽取第 ${i+1} 张身份牌`);
    b.append(asset(CARD_BACK,'背面朝上的亚瑟徽章身份牌'));
    b.addEventListener('click',()=>action('DRAW',{slot:String(i)}));
    grid.append(b);
  }
  content.append(grid);
  showModal('DRAW','命运已在牌背等待',content,'THE FATE OF CAMELOT');
}
function renderIntel(){
  const content=node('div');
  const row=node('div',{class:'role-reveal'});
  row.append(asset(state.selfCard,`你的身份牌：${state.selfRoleName}`));
  const text=node('div',{class:'intel-text'});
  text.append(node('strong',{text:`${state.selfRoleName} · ${state.selfFaction==='GOOD'?'正义阵营':'邪恶阵营'}`}));
  text.append(para(state.privateIntel));
  row.append(text);content.append(row);
  showModal('INTEL','你的身份已经揭晓',content,'PRIVATE · 仅你可见',true);
}
function GameSeatTeam(ids){return (ids||[]).map(id=>getPlayer(id).name).join("、");}
function renderFinished(){
  const win=state.winner==='GOOD';
  const content=node('div');
  content.append(para(state.ending));
  const grid=node('div',{class:'reveal-grid'});
  for(const person of state.reveal||[]){
    const box=node('div',{class:'reveal-person'});
    if(person.card)box.append(asset(person.card,person.role+' 身份牌','final-role-card'));
    box.append(node('div',{class:'reveal-name',text:`${person.seat} · ${person.name}`}));
    box.append(node('span',{class:'role '+(person.faction==='EVIL'?'evil':''),text:person.role}));
    grid.append(box);
  }
  content.append(grid);
  const replay=node('details',{class:'endgame-replay'});
  replay.append(node('summary',{text:'查看本局投票与任务复盘'}));
  const lines=node('div',{class:'replay-lines'});
  for(const ballot of state.voteHistory||[]){
    const yes=Object.values(ballot.votes||{}).filter(Boolean).length;
    lines.append(para(`第 ${ballot.round} 轮第 ${ballot.attempt} 次提名 · ${GameSeatTeam(ballot.team)} · ${yes} 赞成 ${6-yes} 反对 · ${ballot.approved?'通过':'否决'}`));
  }
  for(const quest of state.quests||[])lines.append(para(`第 ${quest.round} 轮任务 · ${GameSeatTeam(quest.team)} · ${quest.fails} 张失败卡`));
  replay.append(lines);content.append(replay);
  if((state.agentNotes||[]).length){
    const minds=node('details',{class:'endgame-replay'});
    minds.append(node('summary',{text:'AI 复盘：他们每轮心里在想什么'}));
    const box=node('div',{class:'replay-lines'});
    for(const agent of state.agentNotes){
      box.append(node('b',{text:`${agent.seat} · ${agent.name}（${agent.role}）`}));
      const notes=agent.notes||[];
      if(!notes.length)box.append(para('（这局没有留下笔记）'));
      for(const note of notes)box.append(para(note));
    }
    minds.append(box);content.append(minds);
  }
  appendButton(content,'再次入席',()=>action('START'),{class:'primary block'});
  showModal('FINISHED',win?'正义迎来了黎明':'黑暗笼罩卡美洛',content,'THE FINAL RECKONING');
}
function renderRules(){
  // R10: actual user-uploaded visual assets, not a generic re-painted CSS codex.
  // The artwork includes decorative generated writing; accurate gameplay rules are
  // kept as selectable DOM text in the disclosure below.
  const pages=[
    ['/assets/user-art/royal-open-intro.png','王国序言'],
    ['/assets/user-art/royal-open-rules.png','游戏规则'],
    ['/assets/user-art/royal-open-roles.png','身份与阵营'],
    ['/assets/user-art/royal-open-quests.png','远征与胜负']
  ];
  const content=node('div',{class:'royal-art-book'});
  const gallery=node('div',{class:'royal-art-gallery'});
  const page=asset(pages[0][0],pages[0][1]+'：皇家典籍原图','royal-art-page');
  page.setAttribute('loading','eager');
  const prev=node('button',{class:'royal-art-nav royal-prev',text:'‹'});
  const next=node('button',{class:'royal-art-nav royal-next',text:'›'});
  prev.type='button';next.type='button';
  prev.setAttribute('aria-label','上一页');next.setAttribute('aria-label','下一页');
  const position=node('div',{class:'royal-art-position',text:'1 / 4 · 王国序言'});
  let index=0;
  const updatePage=()=>{
    page.classList.remove('royal-page-appear');void page.offsetWidth;
    page.src=pages[index][0];page.alt=pages[index][1]+'：皇家典籍插画';
    page.classList.add('royal-page-appear');
    position.textContent=`${index+1} / ${pages.length} · ${pages[index][1]}`;
    prev.disabled=index===0;next.disabled=index===pages.length-1;
  };
  prev.addEventListener('click',()=>{if(index>0){index--;updatePage();}});
  next.addEventListener('click',()=>{if(index<pages.length-1){index++;updatePage();}});
  gallery.append(page,prev,next,position);
  content.append(gallery);
  const transcript=node('details',{class:'royal-art-transcript'});
  transcript.append(node('summary',{text:'文字版准确规则（可展开）'}));
  const columns=node('div',{class:'royal-art-rule-columns'});
  const a=[
    ['身份','一位真人与五名 AI 参与对局。梅林、派西维尔和两位忠臣为正义阵营；莫甘娜与刺客为邪恶阵营。'],
    ['私人情报','抽牌后只查看自己角色依法能够得知的身份线索。不要向其他人展示你的底牌。'],
    ['讨论与组队','队长先公布名单，然后从队长下家开始顺时针每人发言一次，队长最后说；在自己发言后被点名质疑的人，各有一次回应机会；队长复核后进入公投。五轮人数为 2、3、4、3、4。'],
    ['月亮公投','六人匿名投票，揭晓前互相看不到票型。至少四票赞成才出征，连续五次否决邪恶获胜。'],
    ['圣杯任务','只有出征成员提交任务卡。正义只能交成功，邪恶可交失败；六人局一张失败卡即可令任务失败。'],
    ['最终刺杀','正义三次任务成功后，邪恶两人亮明身份、公开商量谁是梅林，然后刺客指认一人。邪恶三次任务失败则直接获胜。'],
    ['公开与秘密','每人的公投票型可回查，任务失败卡匿名；身份直到终局才公开。']
  ];
  for(const [title,text] of a){const section=node('section',{class:'royal-art-rule'});section.append(node('h4',{text:title}),para(text));columns.append(section);}
  transcript.append(columns);content.append(transcript);
  const note=para('插画来自你提供的素材板；游戏规则以上方可展开文字为准。','royal-art-note');
  content.append(note);
  const controls=node('div',{class:'royal-art-foot'});
  const restart=node('button',{class:'book-restart',text:'重新开局'});restart.type='button';restart.onclick=renderRestart;
  controls.append(restart);content.append(controls);
  updatePage();
  showModal('RULES','皇家典籍',content,'CODEX CAMELOT',true);
}

function renderIdentityDossier(){
  if(!state?.selfRole || privacyHidden)return;
  const content=node('div');
  const row=node('div',{class:'role-reveal'});
  row.append(asset(state.selfCard,`你的身份：${state.selfRoleName}`));
  const intel=node('div',{class:'intel-text'});
  intel.append(node('strong',{text:`${state.selfRoleName} · ${state.selfFaction==='GOOD'?'正义阵营':'邪恶阵营'}`}));
  intel.append(para(state.privateIntel||'仅你可见'));
  row.append(intel);content.append(row);
  showModal('DOSSIER','你的身份档案',content,'PRIVATE · 仅本人可见',true);
}
function renderRestart(){
  const c=node('div');c.append(para('重新开局会清空当前对局进度、发言、投票和身份分配。'));
  const row=node('div',{class:'btn-grid'});
  appendButton(row,'取消',closeModal,{class:'subtle'});
  appendButton(row,'确认重新开局',()=>action('RESTART'),{class:'primary'});
  c.append(row);showModal('RESTART','确认重新开局？',c,'RESTART GAME',true);
}
function phaseTitle(){
  const round=state.round||1,leader=getPlayer(state.leader);
  switch(state.phase){
    case 'LOBBY':return ['议会尚未开始','你将与五名具有独立决策能力的 AI 一起揭示王国的命运。'];
    case 'DRAW':return ['选择你的命运','在六张身份牌中选择一张，揭晓你的秘密身份。'];
    case 'INTEL':return ['私人密函','请记住你获得的专属情报，勿让他人识破。'];
    case 'DISCUSSION':return [`第 ${round} 轮 · 圆桌议事`,`由 ${leader.name} 担任队长，需选 ${state.teamSize} 位成员执行任务。`];
    case 'VOTE':return ['提名公投','六名成员同时表决。四票及以上赞成，队伍方能通过。'];
    case 'VOTE_REVEAL':return [state.approved?'队伍通过':'队伍被否决','公投结果已公开；每位成员的票型均可查看。'];
    case 'QUEST':return ['圣杯任务','你是本轮任务成员，请秘密提交你的任务卡。'];
    case 'QUEST_REVEAL':return ['任务结果揭晓','任务卡已匿名统计，无法直接知道失败卡的提交者。'];
    case 'ASSASSINATE':return ['最后的刺杀','三次成功任务后，刺客有一次寻找梅林的机会。'];
    case 'FINISHED':return ['王国已有归属',state.ending];
    default:return ['圆桌议会',''];
  }
}
function renderAction(){
  const panel=$('#action-panel');panel.replaceChildren();
  if(state.phase==='LOBBY'){
    panel.append(heading('故事从此刻开始'));
    appendButton(panel,'开始新的议会',()=>action('START'),{class:'primary block'});
  } else if(state.phase==='DRAW') {
    panel.append(heading('命运抽牌'));
    appendButton(panel,'展开六张身份牌',()=>{lastModalPhase='DRAW';renderDraw();},{class:'primary block'});
  } else if(state.phase==='INTEL') {
    // The private card itself is the focus. One top-right close control advances; no orange buttons.
  } else if(state.phase==='DISCUSSION') {
    const humanLeader=state.leader===1;
    const remaining=Number(state.speakingRemaining||0);
    const stage=state.speakingStage||'MAIN';
    if(state.awaitingProposal){
      panel.append(heading('你是本轮队长 · 先公布名单'));
      panel.append(para('和真实桌游一样，队长先报名单，大家再按顺序发言。发言结束后你还可以复核修改一次。','team-instruction-help'));
      appendTeamPicker(panel);
      if(selected.size===state.teamSize)appendButton(panel,'公布初步名单',()=>submitTeam(),{class:'primary block'});
      return;
    }
    panel.append(heading(stage==='REPLY'?'回应环节':stage==='DONE'?(humanLeader?'队长复核':'讨论结束'):'依次发言'));
    const stageName=stage==='REPLY'?'回应环节':stage==='DONE'?(humanLeader?'队长复核':'讨论结束'):'依次发言';
    if(state.team.length)panel.append(node('div',{class:'proposal-line',text:`${stageName} · ${getPlayer(state.leader).name} 提名 · ${state.team.map(s=>getPlayer(s).name).join('、')}`}));
    if(state.humanTurn){
      panel.append(node('div',{class:'turn-progress'},[node('span',{class:'turn-pulse'}),
        node('div',{class:'turn-text',text:stage==='REPLY'?'你被点名了，可以回应一句':'轮到你发言了'})]));
      if(stage==='REPLY'&&state.replyTrigger)panel.append(node('div',{class:'notice',text:state.replyTrigger}));
      appendSpeechForm(panel,stage==='REPLY'?'回应一句':'说看法、跳身份或点名问人');
    }else if(remaining>0){
      const who=getPlayer(state.nextSpeaker);
      panel.append(node('div',{class:'turn-progress'},[
        node('span',{class:'turn-pulse'}),
        node('div',{class:'turn-text',text:`下一位：${who.name} · 剩余 ${remaining} 人`})
      ]));
      const debateActions=node('div',{class:'debate-controls'});
      appendButton(debateActions,`请 ${who.name} 发言`,()=>{autoSpeaking=false;action('NEXT_SPEAKER');},{class:'primary'});
      appendButton(debateActions,autoSpeaking?'暂停':'连续发言',()=>playSequentially(),{class:'subtle'});
      panel.append(debateActions);
      appendAutoToggle(panel);
    }else if(humanLeader){
      panel.append(node('div',{class:'discussion-complete',text:'大家都说完了。你可以维持名单，或者修改后再进入公投。'}));
      appendTeamPicker(panel);
      const reason=node('input',{class:'text-input'});reason.type='text';reason.maxLength=40;
      reason.placeholder='可选：给大家一句理由（40 字以内）';reason.value=reasonDraft;
      reason.addEventListener('input',()=>{reasonDraft=reason.value;});
      panel.append(reason);
      const changed=[...selected].sort((a,b)=>a-b).join(',')!==[...(state.team||[])].sort((a,b)=>a-b).join(',');
      if(changed && selected.size===state.teamSize){
        appendButton(panel,'改成这支队伍',()=>submitTeam(),{class:'subtle block'});
        appendButton(panel,'确认修改并进入公投',()=>{
          autoSpeaking=false;
          const payload={team:[...selected].sort((a,b)=>a-b).join(',')};
          if(reasonDraft.trim())payload.reason=reasonDraft.trim();
          action('OPEN_VOTE',payload);
        },{class:'primary block'});
      }
      if(!changed)appendButton(panel,'进入公投',()=>{autoSpeaking=false;action('OPEN_VOTE',reasonDraft.trim()?{reason:reasonDraft.trim()}:{});},{class:'primary block'});
    }else{
      panel.append(node('div',{class:'discussion-complete',text:'大家都说完了，队长会复核名单。'}));
      appendButton(panel,'进入公投',()=>{autoSpeaking=false;action('OPEN_VOTE');},{class:'primary block'});
    }
  } else if(state.phase==='VOTE'){
    panel.append(heading('是否赞成这支队伍？'));
    panel.append(para(state.team.map(i=>getPlayer(i).name).join(' · ')));
    const grid=node('div',{class:'btn-grid vote-select'});
    const yes=node('button',{class:'btn physical-card '+(voteChoice===true?'picked':'')});yes.type='button';
    yes.append(asset(VOTE_CARD_YES,'白月亮赞成卡'));yes.setAttribute('aria-label','赞成');yes.onclick=()=>{voteChoice=true;renderAction();};
    const no=node('button',{class:'btn physical-card '+(voteChoice===false?'picked':'')});no.type='button';
    no.append(asset(VOTE_CARD_NO,'黑月亮反对卡'));no.setAttribute('aria-label','反对');no.onclick=()=>{voteChoice=false;renderAction();};
    grid.append(yes,no);panel.append(grid);
    panel.append(para('票型将在所有人提交后揭晓','vote-help'));
    if(voteChoice!==null)appendButton(panel,'确认投票',()=>action('VOTE',{approve:String(voteChoice)}),{class:'primary block'});
  } else if(state.phase==='VOTE_REVEAL'){
    const yes=Object.values(state.votes||{}).filter(Boolean).length;
    panel.append(heading(state.approved?'公投通过 · 远征启程':'公投否决 · 重新提名'));
    panel.append(para(`${yes} 票赞成 · ${6-yes} 票反对  /  ${state.team.map(i=>getPlayer(i).name).join('、')}`));
    if(!state.approved && state.attempt>=4)panel.append(para(`警告：第 ${state.attempt}/5 次提名`, 'vote-warning'));
    // Public votes are anchored to player seats (plus the human's near-table badge).
    // Do not repeat six large copies of the same moon in a second UI grid.
    panel.append(para('席位旁已揭晓每个人的月亮票型，可在「阅读」查看完整记录。','vote-help'));
    appendButton(panel,'继续',()=>action('CONTINUE'),{class:'primary block'});
  } else if(state.phase==='QUEST'){
    panel.append(heading('秘密提交圣杯'));
    const grid=node('div',{class:'btn-grid quest-select'});
    for(const fail of [false,true]){
      const locked=fail && state.selfFaction!=='EVIL';
      const card=node('button',{class:'btn physical-card quest-card'+(questChoice===fail?' picked':'')+(locked?' sealed':'')});
      card.type='button';card.disabled=locked;
      card.setAttribute('aria-label',locked?'黑圣杯已封印':fail?'失败':'成功');
      card.append(asset(fail?QUEST_CARD_NO:QUEST_CARD_YES,fail?'黑色圣杯任务失败卡':'黄金圣杯任务成功卡'));
      card.onclick=()=>{questChoice=fail;renderAction();};grid.append(card);
    }
    panel.append(grid);
    if(questChoice!==null)appendButton(panel,'献上圣杯',()=>action('MISSION',{fail:String(questChoice)}),{class:'primary block'});
  } else if(state.phase==='QUEST_REVEAL'){
    const fail=state.questFails||0;
    const success=fail===0;
    const row=node('div',{class:'quest-big'});
    row.append(asset(success?GRAIL_GOOD:GRAIL_EVIL,success?'成功圣杯':'失败圣杯'));
    const words=node('div');words.append(node('b',{text:success?'任务成功':'任务失败'}),node('small',{text:fail===0?'本次无人提交失败卡':`本次共收到 ${fail} 张失败卡`}));
    row.append(words);panel.append(row);
    appendButton(panel,'进入下一阶段',()=>action('CONTINUE'),{class:'primary block'});
  } else if(state.phase==='ASSASSINATE'){
    const evil=(state.evilSeats||[]).map(id=>getPlayer(id).name).join('、');
    const remaining=Number(state.speakingRemaining||0);
    if(state.humanTurn){
      panel.append(heading('邪恶阵营 · 刺杀前商量'));
      panel.append(para(`你们已经亮明身份（${evil}）。说说你觉得谁是梅林，帮刺客拿主意。`));
      appendSpeechForm(panel,'我觉得梅林是…');
    }else if(remaining>0){
      panel.append(heading('邪恶阵营亮明身份'));
      panel.append(para(`${evil} 正在公开商量谁是梅林。正义玩家不能再发言。`));
      const who=getPlayer(state.nextSpeaker);
      const row=node('div',{class:'debate-controls'});
      appendButton(row,`听 ${who.name} 怎么说`,()=>{autoSpeaking=false;action('NEXT_SPEAKER');},{class:'primary'});
      appendButton(row,autoSpeaking?'暂停':'连续播放',()=>playSequentially(),{class:'subtle'});
      panel.append(row);appendAutoToggle(panel);
    }else if(state.selfRole==='ASSASSIN'){
      panel.append(heading('刺客 · 指认梅林'));
      panel.append(para('点击圆桌姓名锁定目标，确认后无法撤回。'));
      const grid=node('div',{class:'team-picks assassin-picks'});
      for(let id=2;id<=6;id++){
        if((state.knownAllySeats||[]).includes(id))continue;
        const b=node('button',{class:'team-pick'+(assassinTarget===id?' selected':''),text:`${id} · ${getPlayer(id).name}`});
        b.type='button';b.onclick=()=>{assassinTarget=id;renderAction();renderActorState();};grid.append(b);
      }
      panel.append(grid);
      if(assassinTarget)appendButton(panel,`确认刺杀 ${getPlayer(assassinTarget).name}`,()=>action('ASSASSINATE',{target:String(assassinTarget)}),{class:'primary block danger'});
    }else{
      panel.append(heading(`刺客 ${getPlayer(state.assassinSeat).name} 正在作出最后抉择`));
      appendButton(panel,'揭晓最终命运',()=>action('CONTINUE'),{class:'primary block'});
    }
  } else if(state.phase==='FINISHED'){
    panel.append(heading(state.winner==='GOOD'?'正义阵营获胜':'邪恶阵营获胜'));
    panel.append(para(state.ending));
    appendButton(panel,'再开一局',()=>action('START'),{class:'primary block'});
  }
}
function appendAutoToggle(panel){
  const label=node('label',{class:'auto-advance'});
  const box=node('input');box.type='checkbox';box.checked=autoAdvance;
  box.addEventListener('change',()=>setAutoAdvance(box.checked));
  label.append(box,node('span',{text:'自动轮流发言（轮到你时停下）'}));
  panel.append(label);
}
function appendSpeechForm(panel,placeholder){
  const form=node('form',{class:'speak-form'});
  const input=node('input',{class:'text-input'});input.type='text';
  input.placeholder=`${placeholder}（${speechMax()} 字以内）`;input.maxLength=speechMax();input.required=true;
  input.value=speechDraft;input.addEventListener('input',()=>{speechDraft=input.value;});
  const sayButton=node('button',{class:'btn primary',text:'发言'});sayButton.type='submit';
  form.append(input,sayButton);
  form.addEventListener('submit',e=>{e.preventDefault();const t=input.value.trim();if(t){autoSpeaking=false;action('SAY',{text:t});}});
  panel.append(form);
  const pass=node('button',{class:'link-action',text:'这次不说了'});
  pass.type='button';pass.onclick=()=>{autoSpeaking=false;action('PASS');};panel.append(pass);
  setTimeout(()=>input.focus(),0);
}
function appendTeamPicker(panel){
  if(!selected.size && (state.team||[]).length)selected=new Set(state.team||[]);
  panel.append(para(`直接点击圆桌上的姓名选人 · ${selected.size}/${state.teamSize}`,'team-instruction'));
  const pickList=node('details',{class:'seat-pick-fallback'});
  pickList.open=pickListOpen;
  pickList.addEventListener('toggle',()=>{if(pickList.isConnected)pickListOpen=pickList.open;});
  pickList.append(node('summary',{text:'从名单选人（含自己）'}));
  const grid=node('div',{class:'team-picks'});
  for(let id=1;id<=6;id++){
    const name=getPlayer(id).name;
    const btn=node('button',{class:'team-pick'+(selected.has(id)?' selected':''),text:id===1?'1 · 我':`${id} · ${name}`});
    btn.type='button';btn.addEventListener('click',()=>togglePick(id));grid.append(btn);
  }
  pickList.append(grid);panel.append(pickList);
}
function togglePick(id){
  if(state?.phase==='ASSASSINATE'&&state.selfRole==='ASSASSIN'&&Number(state.speakingRemaining||0)===0){
    if(id!==1 && !(state.knownAllySeats||[]).includes(id)){
      assassinTarget=id;renderAction();renderActorState();
    }
    return;
  }
  if(!humanCanPick())return;
  if(selected.has(id))selected.delete(id);
  else if(selected.size<state.teamSize)selected.add(id);
  else notice(`本轮最多选 ${state.teamSize} 人`);
  // Preserve currently typed message and re-render only pick controls.
  $$('.team-picks .team-pick').forEach((b,i)=>b.classList.toggle('selected',selected.has(i+1)));
  $$('.seat-marker').forEach(b=>b.classList.toggle('selected',selected.has(Number(b.dataset.seat))));
  const count=$('.team-instruction');if(count)count.textContent=`点击姓名选择队员 · ${selected.size}/${state.teamSize}`;
  const selfBtn=$('#self-seat-pick');if(selfBtn){selfBtn.classList.toggle('selected',selected.has(1));selfBtn.setAttribute('aria-pressed',String(selected.has(1)));selfBtn.textContent=selected.has(1)?'✓ 我已入队':'＋ 我 · 张仁祥';}
  // Reconstruct only contextual actions, never touch the dialogue state.
  const fold=$('.speak-fold');if(fold)speechFoldOpen=fold.open;
  const picks=$('.seat-pick-fallback');if(picks)pickListOpen=picks.open;
  renderAction();
}
async function submitTeam(){
  if(selected.size!==state.teamSize){notice(`必须选择 ${state.teamSize} 位队员`);return;}
  await action('PROPOSE',{team:[...selected].sort((a,b)=>a-b).join(',')});
}
function renderQuests(){
  const root=$('#quest-track');root.replaceChildren();
  const sizes=[2,3,4,3,4],ordinal=['Ⅰ','Ⅱ','Ⅲ','Ⅳ','Ⅴ'];
  for(let i=1;i<=5;i++){
    const result=state.quests.find(q=>q.round===i);
    const mode=result?(result.success?'good':'evil'):(i===state.round?'current':'pending');
    const cell=node('div',{class:`quest-icon quest-${mode}${result?' done '+mode:''}`});
    cell.dataset.quest=String(i);
    const title=`第 ${i} 次远征，${sizes[i-1]} 人，${result?(result.success?'成功':'失败'):(i===state.round?'当前轮':'未开始')}`;
    cell.setAttribute('aria-label',title);cell.setAttribute('title',title);
    const coin=node('div',{class:'quest-coin'});
    coin.append(asset(result?(result.success?STAR_GOOD:STAR_EVIL):STAR_IDLE,'','quest-coin-star'));
    const num=node('span',{class:'quest-number',text:ordinal[i-1]});
    const size=node('span',{class:'quest-required',text:`${sizes[i-1]}人`});
    cell.append(coin,num,size);
    if(!result&&i===state.round&&!['LOBBY','DRAW','INTEL'].includes(state.phase))cell.setAttribute('aria-current','step');
    root.append(cell);
  }
}

function renderLog(){
  const root=$('#dialogue-list');root.replaceChildren();
  const filterBar=$('#log-filters');filterBar.replaceChildren();filterBar.hidden=!fullLog;
  if(fullLog){
    for(const [id,label] of [['ALL','全部'],['SPEECH','发言'],['VOTES','公投票型'],['EVENT','事件']]){
      const b=node('button',{class:'log-filter'+(logFilter===id?' active':''),text:label});b.type='button';
      b.onclick=()=>{logFilter=id;renderLog();};filterBar.append(b);
    }
    if(logFilter==='VOTES'){
      const ballots=state.voteHistory||[];
      if(!ballots.length){root.append(para('本局尚无已揭晓的公投。','empty'));return;}
      for(const b of [...ballots].reverse()){
        const box=node('section',{class:'ballot-history-row'});
        box.append(node('h3',{text:`第 ${b.round} 轮 · 第 ${b.attempt} 次提名 · ${b.approved?'通过':'否决'}`}));
        box.append(para(`队伍：${GameSeatTeam(b.team)}`,'ballot-team'));
        const votes=node('div',{class:'ballot-history-votes'});
        for(let id=1;id<=6;id++){
          const item=node('div',{class:'ballot-history-voter'});
          item.append(asset(b.votes?.[String(id)]?MOON_YES:MOON_NO,b.votes?.[String(id)]?'赞成':'反对'));
          item.append(node('span',{text:getPlayer(id).name}));votes.append(item);
        }
        box.append(votes);root.append(box);
      }
      root.scrollTop=0;return;
    }
    const timeline=state.timeline||[];
    const events=timeline.map((text,i)=>({id:i+1,text:String(text),speech:/^#\d+ [^：]+：/.test(text)}))
      .filter(e=>logFilter==='ALL'||(logFilter==='SPEECH'?e.speech:!e.speech));
    if(!events.length){root.append(para('暂无可显示的公开记录','empty'));return;}
    for(const item of events){
      const block=node('div',{class:'dialogue'+(item.speech?'':' event-entry')});
      if(item.speech){
        const colon=item.text.indexOf('：');
        block.append(node('b',{text:item.text.slice(0,colon)}));
        block.append(para(item.text.slice(colon+1)));
      } else {
        block.append(node('b',{text:'议会事件 · '+item.id}));
        block.append(para(item.text));
      }
      root.append(block);
    }
  } else {
    // Recent speeches stay scrollable (newest at the bottom) so auto-played turns are not missed.
    const entries=(state.messages||[]).slice(-6);
    if(!entries.length){root.append(para('火光摇曳，圆桌议事尚未开始。','empty'));return;}
    for(const entry of entries){
      const block=node('div',{class:'dialogue'+(entry.seat===1?' mine':'')});
      block.append(node('b',{text:`${entry.seat} · ${entry.name}`}));
      block.append(para(entry.text));
      root.append(block);
    }
  }
  root.scrollTop=root.scrollHeight;
}
function render(){
  if(!state)return;
  const phaseKey=`${state.session||0}:${state.phase}:${state.round||0}:${state.attempt||0}`;
  if(phaseKey!==currentPhaseKey){
    // Never retain a stale team across proposals or game restarts.
    selected.clear();speechDraft='';speechFoldOpen=false;pickListOpen=false;questChoice=null;assassinTarget=0;
    speechCueSeat=0;pendingSpeakerId=0;clearTimeout(speechCueTimer);
    currentPhaseKey=phaseKey;
  }
  document.body.dataset.phase=state.phase;
  $('#phase-name').textContent=phaseNames[state.phase]||state.phase;
  $('#round-name').textContent=state.phase==='LOBBY'?'静候开局':
    `第 ${state.round} 轮 · ${getPlayer(state.leader).name} 队长 · ${state.teamSize} 人${state.attempt>1?' · 提名 '+state.attempt+'/5':''}`;
  const [title,desc]=phaseTitle();
  $('#panel-title').textContent=title;
  $('#panel-subtitle').textContent=desc;

  $('#phase-hint').textContent=desc;

  const me=Boolean(state.selfRole);
  $('#identity-mini').hidden=!me;
  if(me){$('#mini-role-card').src=privacyHidden?CARD_BACK:state.selfCard;$('#mini-role-name').textContent=privacyHidden?'身份已遮蔽':state.selfRoleName;$('#mini-faction').textContent=privacyHidden?'仅本人可见':(state.selfFaction==='GOOD'?'正义阵营':'邪恶阵营');$('#identity-mini').classList.toggle('privacy-hidden',privacyHidden);$('#privacy-eye-icon').src=privacyHidden?'/assets/icons/eye-off.svg':'/assets/icons/eye.svg';}
  renderQuests();renderAction();renderLog();
  const last=state.lastSpeaker||0;
  for(const marker of $$('.seat-marker')){
    const id=Number(marker.dataset.seat);
    const player=getPlayer(id);
    marker.classList.toggle('captain',id===state.leader && !['LOBBY','DRAW','INTEL'].includes(state.phase));
    marker.classList.toggle('nominated',(state.team||[]).includes(id));
    marker.querySelector('.seat-expedition')?.setAttribute('title','本轮出征成员');
    marker.classList.toggle('assassin-target',state.phase==='ASSASSINATE'&&assassinTarget===id);
    let vote=marker.querySelector('.seat-vote-token');
    if(state.phase==='VOTE_REVEAL'&&state.votes && Object.hasOwn(state.votes,String(id))){
      if(!vote){vote=node('img',{class:'seat-vote-token'});marker.append(vote);}
      vote.src=state.votes[String(id)]?MOON_YES:MOON_NO;
      vote.alt=state.votes[String(id)]?'赞成票':'反对票';
    }else if(vote)vote.remove();
    marker.title=player.name+(player.personaTitle?' · '+player.personaTitle:'');
    marker.classList.toggle('selected',state.phase==='DISCUSSION'&&state.leader===1&&selected.has(id));
    marker.disabled=!(humanCanPick()||
      (state.phase==='ASSASSINATE'&&state.selfRole==='ASSASSIN'&&Number(state.speakingRemaining||0)===0&&id!==1&&!(state.knownAllySeats||[]).includes(id)));
  }
  const humanVote=$('#self-vote-badge');
  if(humanVote){const visible=state.phase==='VOTE_REVEAL'&&Object.hasOwn(state.votes||{},'1');
    humanVote.hidden=!visible;
    if(visible){humanVote.querySelector('img').src=state.votes['1']?MOON_YES:MOON_NO;
      humanVote.querySelector('img').alt=state.votes['1']?'赞成':'反对';}}
  const selfPick=$('#self-seat-pick');
  if(selfPick){const show=humanCanPick();selfPick.hidden=!show;
    selfPick.classList.toggle('selected',selected.has(1));
    selfPick.setAttribute('aria-pressed',String(selected.has(1)));
    selfPick.textContent=selected.has(1)?'✓ 我已入队':'＋ 我 · 张仁祥';}
  renderActorState();
  if(['DRAW','INTEL','FINISHED'].includes(state.phase)){
    if(lastModalPhase!==state.phase){
      lastModalPhase=state.phase;
      if(state.phase==='DRAW')renderDraw();
      else if(state.phase==='INTEL')renderIntel();
      else renderFinished();
    }
  }else if(['DRAW','INTEL','FINISHED'].includes(activeModal)){
    closeModal();lastModalPhase='';
  }
}
$('#rules-open').addEventListener('click',renderRules);
$('#privacy-eye').addEventListener('click',event=>{event.stopPropagation();privacyHidden=!privacyHidden;render();});
$('#identity-mini').setAttribute('tabindex','0');
$('#mini-role-card').addEventListener('click',()=>{
  if(matchMedia('(hover: none)').matches && !$('#identity-mini').classList.contains('touch-ready')){
    $('#identity-mini').classList.add('touch-ready');$('#identity-mini').focus();
  }else renderIdentityDossier();
});
$('#identity-mini').addEventListener('focusout',event=>{
  if(!$('#identity-mini').contains(event.relatedTarget))$('#identity-mini').classList.remove('touch-ready');
});


let closingIntel=false;
async function finishIntelFromClose(){
  if(closingIntel||activeModal!=='INTEL')return;
  closingIntel=true;
  const src=$('.modal .role-reveal img');const dst=$('#mini-role-card');
  if(src&&dst&&!matchMedia('(prefers-reduced-motion: reduce)').matches){
    const a=src.getBoundingClientRect(),b=dst.getBoundingClientRect();
    $('#identity-mini').classList.add('fly-targeting');
    const flying=src.cloneNode();flying.className='flying-role-card';
    Object.assign(flying.style,{position:'fixed',left:a.left+'px',top:a.top+'px',width:a.width+'px',height:a.height+'px',margin:0,zIndex:'100',pointerEvents:'none',objectFit:'cover'});
    document.body.append(flying);
    $('#overlay').classList.add('card-returning');
    const deltaX=b.left-a.left,deltaY=b.top-a.top;
    const scaleX=b.width/a.width,scaleY=b.height/a.height;
    // WAAPI keeps the moving card visible even when Chromium coalesces frames.
    const movement=flying.animate([
      {transform:'translate(0,0) scale(1,1)',opacity:1},
      {transform:`translate(${deltaX}px,${deltaY}px) scale(${scaleX},${scaleY})`,opacity:.96}
    ],{duration:440,easing:'cubic-bezier(.22,1,.36,1)',fill:'forwards'});
    await movement.finished.catch(()=>{});
    flying.remove();
    $('#identity-mini').classList.remove('fly-targeting');
  }
  $('#overlay').classList.remove('card-returning');
  await action('CONTINUE');closingIntel=false;
}
$('#modal-close').addEventListener('click',()=>{if(activeModal==='INTEL')finishIntelFromClose();else closeModal();});
$('#show-log').addEventListener('click',()=>{
  fullLog=!fullLog;
  $('.dialogue-panel').classList.toggle('expanded',fullLog);
  $('#show-log').textContent=fullLog?'收起':'阅读';
  renderLog();
});
document.addEventListener('keydown',e=>{
  if(e.key==='Escape'&&activeModal==='INTEL'){e.preventDefault();finishIntelFromClose();return;}
  if(e.key==='Escape'&&fullLog){fullLog=false;$('.dialogue-panel').classList.remove('expanded');$('#show-log').textContent='阅读';renderLog();}
  else if(e.key.toLowerCase()==='h'&&!['INPUT','TEXTAREA'].includes(document.activeElement?.tagName)){
    document.body.classList.toggle('cinematic-view');
    notice(document.body.classList.contains('cinematic-view')?'已隐藏界面 · 按 H 恢复':'已恢复游戏界面');
  }
});
$$('.seat-marker').forEach(b=>b.addEventListener('click',()=>togglePick(Number(b.dataset.seat))));
$('#self-seat-pick').addEventListener('click',()=>togglePick(1));
reload();
