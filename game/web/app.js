'use strict';
const $=s=>document.querySelector(s);
const $$=s=>[...document.querySelectorAll(s)];
const CAPABILITY_STORAGE_KEY='avalon.apiCapability';
const capabilityMeta=document.querySelector('meta[name="avalon-capability"]');
let apiCapability=capabilityMeta?.content||'';
if(apiCapability){
  try{sessionStorage.setItem(CAPABILITY_STORAGE_KEY,apiCapability);}catch{}
  capabilityMeta.remove();
  history.replaceState(null,'','/'+location.search);
}else{
  try{apiCapability=sessionStorage.getItem(CAPABILITY_STORAGE_KEY)||'';}catch{}
}
function apiHeaders(headers={}){
  return apiCapability?{...headers,'X-Avalon-Capability':apiCapability}:headers;
}
const CLASSIC_CARDS=new URLSearchParams(location.search).get('cards')==='original';
const MOON_YES=CLASSIC_CARDS?'/assets/avalon-tokens/vote-approve-moon.webp':'/assets/user-art/moon-approve.png';
const VOTE_CARD_YES=CLASSIC_CARDS?'/assets/avalon-tokens/card-vote-approve.webp':'/assets/cardcraft/vote-approve.webp';
const VOTE_CARD_NO=CLASSIC_CARDS?'/assets/avalon-tokens/card-vote-reject.webp':'/assets/cardcraft/vote-reject.webp';
const QUEST_CARD_YES=CLASSIC_CARDS?'/assets/avalon-tokens/card-quest-success.webp':'/assets/user-art/grail-success.png';
const QUEST_CARD_NO=CLASSIC_CARDS?'/assets/avalon-tokens/card-quest-fail.webp':'/assets/user-art/grail-fail.png';
const MOON_NO=CLASSIC_CARDS?'/assets/avalon-tokens/vote-reject-moon.webp':'/assets/user-art/moon-reject.png';
const QUEST_SHIELD_GOLD='/assets/user-art/quest-shield-gold.webp';
const QUEST_SHIELD_DARK='/assets/user-art/quest-shield-dark.webp';
const CARD_BACK=CLASSIC_CARDS?'/assets/role-cards/card-back-crest.webp':'/assets/user-art/identity-back-tree.png';
const phaseNames={LOBBY:'准备入席',DRAW:'抽牌',INTEL:'身份揭晓',DISCUSSION:'圆桌议事',VOTE:'全员公投',VOTE_REVEAL:'公投揭晓',QUEST:'圣杯任务',ASSASSINATE:'最终刺杀',FINISHED:'终局'};
const phaseIntroPhases=new Set(['DISCUSSION','VOTE','QUEST','QUEST_REVEAL','ASSASSINATE']);
const phaseIntroMotion=matchMedia('(min-width: 1000px) and (prefers-reduced-motion: no-preference)');
const identityMotion=matchMedia('(prefers-reduced-motion: no-preference)');
const identityFaces=new Map();
let drawOrigin=null, closingIntel=false;
let privacyHidden=true;
let currentPhaseKey="", reviewKey="", speechDraft="", pickListOpen=false;
let pendingSpeakerId=0, speechCueSeat=0, speechCueTimer=null, questChoice=null, assassinTarget=0;

let reasonDraft='';
let scheduledTurn=null, automaticError=false, phaseIntro=null;
let state=null,busy=false,selected=new Set(),toastId=null,activeModal='',lastModalPhase='',fullLog=false,voteChoice=null,logFilter="ALL";
let logFollows=true,logScrolling=false;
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
  b.type='button';
  if(opts.disabled)b.dataset.lock='true';
  b.addEventListener('click',action);parent.append(b);return b;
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
  activeMessage: 0,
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

    bubble.dataset.seat=String(seatNum);
    bubble.style.setProperty('--speech-length',String((text||'').length));
    bubble.setAttribute('aria-label',getPlayer(seatNum).name+'发言');
    const textEl = node('div', { class: 'speech-bubble-inner' });
    textEl.setAttribute('aria-hidden','true');
    bubble.replaceChildren(textEl,node('span',{class:'sr-only',text}));

    // Make visible
    bubble.classList.remove('fade-out');
    bubble.classList.add('visible');

    // Activate speaking aura on seat marker
    this.activeBubble = bubble;
    this.activeSeat = seatNum;
    this.activeMessage = options.messageId || 0;
    this.isTyping = true;
    speechCueSeat = seatNum;
    renderActorState();

    this.currentPromise = new Promise(resolve => {
      this.currentResolver = resolve;

      this.typewriter.streamText(textEl, text, {
        ...options,
        speedMultiplier: options.speedMultiplier || 1.18,
        onComplete: () => {
          this.isTyping = false;
          if (this.activeBubble) this.activeBubble.classList.remove('typing');
          const contentLen = (text || '').length;
          const holdMs = Math.min(6500, Math.max(1200, 700 + contentLen * 32));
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
          this.activeMessage = 0;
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
    this.activeMessage = 0;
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
function speechMax(){return Number(state?.speechMaxChars||80);}
function getPlayer(id){return state?.players?.find(p=>p.seat===id)||{name:`${id}号`,seat:id};}
async function reload(){
  try{let r=await fetch('/api/state',{cache:'no-store',headers:apiHeaders()});if(!r.ok)throw new Error(r.status===401?'请使用启动终端显示的私密链接':'服务器未响应');state=await r.json();render();startAutoPlay();return true;}
  catch(err){notice('无法连接 Java 游戏服务：'+err.message);}
}
async function action(type,data={},transition){
  if(busy||phaseIntro)return false;
  busy=true;
  renderButtonsEnabled();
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
    const response=await fetch('/api/action',{method:'POST',headers:apiHeaders({'Content-Type':'application/x-www-form-urlencoded'}),body:payload});
    if(!response.ok)throw new Error('HTTP '+response.status);
    const result=await response.json();
    if(!result.ok){notice(result.error||'操作未成功');return false;}
    if(type==='DRAW'&&result.state.selfCard){
      await identityFace(result.state.selfCard).decode().catch(()=>{});
    }
    if(transition)await transition;
    if(type==='CONTINUE'&&state?.phase==='INTEL')closeModal();
    state=result.state;automaticError=false;
    // The completed speaker must never continue to override the NEXT turn label.
    if(type==='NEXT_SPEAKER'){
      pendingSpeakerId=0;
      clearTimeout(speechCueTimer);
      const speakerId=Number(state?.lastSpeaker||0);
      const lastMsg=state?.messages?.[state.messages.length-1];
      if(speakerId && lastMsg && lastMsg.seat===speakerId){
        SpeechBubbleManager.showSpeech(speakerId,lastMsg.text,{messageId:lastMsg.id});
      }
    }
    // Draw and reveal identity should open their new modal even if old one was open.
    if(type==='START'||type==='DRAW'||type==='RESTART'){
      lastModalPhase='';voteChoice=null;privacyHidden=type!=='DRAW';
      SpeechBubbleManager.clear();speechCueSeat=0;pendingSpeakerId=0;
    }
    if(type==='VOTE')voteChoice=null;
    if(type==='MISSION')questChoice=null;
    if(type==='ASSASSINATE')assassinTarget=0;
    if(type==='SAY'||type==='PASS')speechDraft='';
    if(type==='SAY'){
      const lastMsg=state?.messages?.[state.messages.length-1];
      if(lastMsg && lastMsg.seat===1){
        SpeechBubbleManager.showSpeech(1,lastMsg.text,{messageId:lastMsg.id});
      }
    }
    if(type==='OPEN_VOTE')reasonDraft='';
    render();
    return true;
  } catch(err){notice('请求失败：'+err.message);return false;}
  finally{
    busy=false;pendingSpeakerId=0;
    renderActorState();renderButtonsEnabled();
    startAutoPlay();
  }
}
function automaticStep(){
  if(!state||state.humanTurn||state.awaitingProposal)return null;
  const {phase,speakingRemaining,leader,selfRole}=state;
  if(phase==='DISCUSSION'||phase==='ASSASSINATE'){
    if(speakingRemaining>0)return ['NEXT_SPEAKER',450];
    if(phase==='DISCUSSION'&&leader!==1)return ['OPEN_VOTE',950];
    if(phase==='ASSASSINATE'&&selfRole!=='ASSASSIN')return ['CONTINUE',950];
  }
  if(phase==='VOTE_REVEAL'||phase==='QUEST_REVEAL')return ['CONTINUE',5000];
  return null;
}
async function startAutoPlay(){
  if(busy||phaseIntro||automaticError||scheduledTurn?.state===state)return;
  const step=automaticStep();
  if(!step)return;
  const turn={state};
  scheduledTurn=turn;
  await SpeechBubbleManager.awaitCurrent();
  const [type,delay]=step;
  await new Promise(resolve=>setTimeout(resolve,delay));
  if(scheduledTurn!==turn)return;
  if(turn.state!==state||busy||phaseIntro){scheduledTurn=null;return;}
  const ok=await action(type);
  if(!ok){
    scheduledTurn=null;
    automaticError=true;
    renderAction();
  }
}
function appendAutomaticStatus(panel,title){
  panel.classList.add('table-wait');
  const titleEl=heading(title);
  if(!title)titleEl.dataset.speakerLine='';
  panel.append(titleEl);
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
  const line=$('.table-wait [data-speaker-line]');
  if(line){
    const speaker=pendingSpeakerId||speechCueSeat||state.nextSpeaker;
    const label=speaker===1?'你':getPlayer(speaker).name;
    const text=pendingSpeakerId?label+'正在思考…':speechCueSeat?label+'正在发言':'接下来是 '+label;
    if(line.textContent!==text)line.textContent=text;
  }
  $$('#dialogue-list [data-message]').forEach(entry=>entry.classList.toggle('current-speech',
    Number(entry.dataset.message)===SpeechBubbleManager.activeMessage));
  // Expose one reliable status for screen readers and visual QA.
  document.body.dataset.actorState=pendingSpeakerId?'thinking':speechCueSeat?'speaking':'idle';
}
function renderButtonsEnabled(){
  const panel=$('#action-panel');
  panel.setAttribute('aria-busy',String(busy));
  $$('#action-panel button, #modal-body button').forEach(b=>{b.disabled=busy||Boolean(b.dataset.lock);});
  $$('#action-panel input[type=text]').forEach(input=>{input.readOnly=busy;});
}
function showModal(type,title,body,eyebrow='THE ROUND TABLE',dismissible=false){
  activeModal=type;
  const overlay=$('#overlay');
  overlay.dataset.modal=type;
  overlay.classList.remove('endgame-arrival');
  if(type!=='FINISHED')delete overlay.dataset.winner;
  $('#modal-eyebrow').textContent=eyebrow;
  $('#modal-title').textContent=title;
  $('#modal-body').replaceChildren(body);
  overlay.hidden=false;
  $('#modal-close').hidden=!dismissible;
}
function closeModal(){activeModal='';$('#overlay').hidden=true;}
function identityFace(src){
  if(!identityFaces.has(src))identityFaces.set(src,asset(src,'','identity-face'));
  return identityFaces.get(src);
}
async function drawIdentity(button,slot){
  if(busy)return;
  drawOrigin=button.firstElementChild.getBoundingClientRect();
  button.classList.add('drawing-card');
  try{
    await action('DRAW',{slot:String(slot)});
  }finally{
    drawOrigin=null;
    button.classList.remove('drawing-card');
  }
}
function renderDraw(){
  const grid=node('div',{class:'card-picker'});
  for(let i=0;i<6;i++){
    const button=node('button',{class:'draw-card'});button.type='button';
    button.setAttribute('aria-label',`抽取第 ${i+1} 张身份牌`);
    button.append(asset(CARD_BACK,''));
    button.addEventListener('click',()=>drawIdentity(button,i));
    grid.append(button);
  }
  showModal('DRAW','抽一张身份牌',grid,'');
  grid.firstElementChild.focus({preventScroll:true});
  // Warm every possible face equally while the deck is on screen.
  for(const role of ['merlin','percival','servant','servant-2','morgana','assassin']){
    identityFace(`/assets/role-cards/role-${role}-card.webp`).decode().catch(()=>{});
  }
}
function identityIntel(){
  const seats=(state.privateKnowledgeSeats||[]).map(id=>`${id}号${getPlayer(id).name}`).join('、');
  if(!seats)return '';
  switch(state.selfRole){
    case 'MERLIN':return `邪恶阵营：${seats}`;
    case 'PERCIVAL':return `梅林候选：${seats}。一位是莫甘娜。`;
    case 'MORGANA':return `刺客同伴：${seats}`;
    case 'ASSASSIN':return `同伴莫甘娜：${seats}`;
    default:return '';
  }
}
function renderIntel(){
  const face=identityFace(state.selfCard);
  const turn=Boolean(drawOrigin&&identityMotion.matches);
  const rotor=node('span',{class:'identity-rotor'},[face]);
  if(turn)rotor.append(asset(CARD_BACK,'','identity-back'));
  const portrait=node('button',{class:'identity-portrait','data-faction':state.selfFaction,disabled:turn},[rotor]);
  portrait.type='button';
  portrait.setAttribute('aria-label','收起身份牌，进入议事');
  const details=node('div',{class:'identity-details'});
  details.append(para(state.selfFaction==='GOOD'?'正义阵营':'邪恶阵营','identity-faction'));
  const intel=identityIntel();
  if(intel)details.append(para(intel,'identity-intel'));
  showModal('INTEL',state.selfRoleName,node('div',{class:'identity-reveal'},[portrait,details]),'');
  if(!turn){
    portrait.focus({preventScroll:true});
    return;
  }
  portrait.dataset.lock='true';
  const destination=portrait.getBoundingClientRect();
  const x=drawOrigin.left-destination.left,y=drawOrigin.top-destination.top;
  const scale=Math.min(drawOrigin.width/destination.width,drawOrigin.height/destination.height);
  const duration=380;
  portrait.animate([
    {transform:`translate3d(${x}px,${y}px,0) scale(${scale})`},
    {transform:'translate3d(0,0,0) scale(1)'}
  ],{duration,easing:'cubic-bezier(.22,.75,.29,1)'});
  const flip=rotor.animate([
    {transform:'rotateY(180deg)',offset:0},
    {transform:'rotateY(180deg)',offset:.22,easing:'ease-in-out'},
    {transform:'rotateY(0deg)',offset:1}
  ],{duration});
  for(const element of [$('#modal-title'),details]){
    element.animate([{opacity:0},{opacity:1}],{delay:175,duration:205,fill:'backwards'});
  }
  flip.finished.then(()=>{
    rotor.querySelector('.identity-back')?.remove();
    if(activeModal==='INTEL'){
      delete portrait.dataset.lock;
      renderButtonsEnabled();
      portrait.focus({preventScroll:true});
    }
  },()=>{});
}
function GameSeatTeam(ids){return (ids||[]).map(id=>getPlayer(id).name).join("、");}
function renderFinished(){
  const blueWins=state.winner==='GOOD';
  const outcome=state.selfFaction===state.winner?'你获胜了':'你落败了';
  const content=node('div',{class:'endgame-content'});
  content.append(node('p',{class:'endgame-reason',text:`${outcome} · ${state.ending}`}));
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
  for(const quest of state.quests||[]){
    const result=quest.fails?`失败 · ${quest.fails} 张失败卡`:'成功';
    lines.append(para(`第 ${quest.round} 轮任务 · ${GameSeatTeam(quest.team)} · ${result}`));
  }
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
  appendButton(content,'再次入席',()=>action('START'),{class:'primary'});
  const overlay=$('#overlay');
  overlay.dataset.winner=state.winner;
  showModal('FINISHED',blueWins?'蓝方胜利':'红方胜利',content,'');
  if(!matchMedia('(min-width: 1000px) and (prefers-reduced-motion: no-preference)').matches)return;
  const heading=$('#modal-title');
  const bounds=heading.getBoundingClientRect();
  heading.style.setProperty('--outcome-travel',`${(innerHeight-bounds.height)/2-bounds.top}px`);
  overlay.classList.add('endgame-arrival');
  heading.addEventListener('animationend',()=>overlay.classList.remove('endgame-arrival'),{once:true});
}
function renderRules(){
  // Keep the illustrated covers and use authored type for the printed pages.
  const pages=[
    ['/assets/user-art/royal-open-intro.png','王国序言'],
    ['/assets/user-art/royal-open-rules.png','游戏规则'],
    ['/assets/user-art/royal-open-roles.png','身份与阵营'],
    ['/assets/user-art/royal-open-quests.png','远征与胜负']
  ];
  const content=node('div',{class:'royal-art-book'});
  const gallery=node('div',{class:'royal-art-gallery'});
  let page=asset(pages[0][0],pages[0][1]+'：皇家典籍原图','royal-art-page');
  page.setAttribute('loading','eager');
  const prev=node('button',{class:'royal-art-nav royal-prev',text:'‹'});
  const next=node('button',{class:'royal-art-nav royal-next',text:'›'});
  prev.type='button';next.type='button';
  prev.setAttribute('aria-label','上一页');next.setAttribute('aria-label','下一页');
  const position=node('div',{class:'royal-art-position',text:'王国序言'});
  const spread=node('div',{class:'royal-book-spread'},[page]);
  if(typeof initBookSpread==='function')initBookSpread(spread,page,pages.map(item=>item[0]));
  let index=0,turning=false;
  const updateControls=()=>{
    prev.disabled=turning||index===0;
    next.disabled=turning||index===pages.length-1;
    for(const button of [prev,next]){
      if(button.disabled)button.dataset.lock='true';
      else delete button.dataset.lock;
    }
    position.textContent=pages[index][1];
  };
  const turnPage=async direction=>{
    const target=index+direction;
    if(turning||target<0||target>=pages.length)return;
    turning=true;
    updateControls();
    const incoming=new Image();
    incoming.src=pages[target][0];
    try{
      await Promise.all([page.decode(),incoming.decode()]);
    }catch{
      turning=false;updateControls();notice('书页加载失败，请再翻一次。');return;
    }
    const finishTurn=matchMedia('(prefers-reduced-motion: reduce)').matches
      ? null : await animateBookTurn(spread,page,incoming,direction);
    incoming.alt=pages[target][1]+'：皇家典籍插画';
    incoming.className='royal-art-page';
    page.replaceWith(incoming);
    page=incoming;
    if(finishTurn)finishTurn();else if(typeof syncBookSpread==='function')syncBookSpread(spread,page);
    index=target;
    turning=false;
    updateControls();
  };
  prev.addEventListener('click',()=>turnPage(-1));
  next.addEventListener('click',()=>turnPage(1));
  gallery.append(spread,prev,next,position);
  content.append(gallery);
  const transcript=node('details',{class:'royal-art-transcript'});
  transcript.append(node('summary',{text:'阅读文字版规则'}));
  const columns=node('div',{class:'royal-art-rule-columns'});
  const a=[
    ['身份','六人对局。梅林、派西维尔与两名亚瑟忠臣属于正义阵营，莫甘娜与刺客属于邪恶阵营。'],
    ['私人情报','抽牌后只查看自己角色依法能够得知的身份线索。不要向其他人展示你的底牌。'],
    ['讨论与组队','队长先公布名单。从队长下家开始顺时针发言，队长最后说。发言后又被点名的玩家可以回应一次，每次提名最多三人回应。队长复核后进入公投。五轮人数为 2、3、4、3、4。'],
    ['月亮公投','六人秘密投票，揭晓时公开每个席位的票。至少四票赞成才出征。同一轮连续五次否决，邪恶获胜。'],
    ['圣杯任务','只有出征成员提交任务卡。正义只能交成功，邪恶可交失败；六人局一张失败卡即可令任务失败。'],
    ['最终刺杀','正义三次任务成功后，邪恶两人亮明身份、公开商量谁是梅林，然后刺客指认一人。邪恶三次任务失败则直接获胜。'],
    ['公开与秘密','每人的公投票型可回查，任务失败卡匿名；进入刺杀阶段时邪恶阵营亮明身份，终局公开全部身份。']
  ];
  for(const [title,text] of a){const section=node('section',{class:'royal-art-rule'});section.append(node('h4',{text:title}),para(text));columns.append(section);}
  transcript.append(columns);content.append(transcript);
  const controls=node('div',{class:'royal-art-foot'});
  const restart=node('button',{class:'book-restart',text:'重新开局'});restart.type='button';restart.onclick=renderRestart;
  controls.append(restart);content.append(controls);
  updateControls();
  showModal('RULES','皇家典籍',content,'CODEX CAMELOT',true);
}

function renderModelApi(){
  const saved=state?.modelApi||{};
  const providers=[['opencode_go','OpenCode Go'],['deepseek','DeepSeek Flash'],['glm','GLM Flash']];
  const provider=node('select');
  for(const [value,label] of providers){
    const option=node('option',{text:value==='opencode_go'?`${label} · 低价随机`:label});
    option.value=value;provider.append(option);
  }
  const currentProvider={OPENCODE_GO_CONFIGURED:'opencode_go',DEEPSEEK_CONFIGURED:'deepseek',GLM_CONFIGURED:'glm'};
  provider.value=saved.provider||currentProvider[state?.aiMode]||'opencode_go';
  const key=node('input');key.type='password';key.required=true;key.maxLength=512;
  key.autocomplete='off';key.spellcheck=false;
  const form=node('form',{class:'model-api-form'},[
    node('label',{text:'服务'},[provider]),
    node('label',{text:'API Key'},[key])
  ]);
  if(saved.provider){
    const label=providers.find(([id])=>id===saved.provider)?.[1];
    form.append(para(`${label} 已保存${saved.nextGame?' · 下局生效':''}`,'model-api-status'));
  }
  const controls=node('div',{class:'model-api-actions'});
  if(saved.provider)appendButton(controls,'移除 Key',async()=>{
    if(await action('CLEAR_MODEL_API')){
      closeModal();
      notice(saved.nextGame?'已移除，下局生效':'已移除');
    }
  },{class:'subtle'});
  const save=node('button',{class:'btn primary',text:'保存',disabled:busy});
  save.type='submit';controls.append(save);form.append(controls);
  form.addEventListener('submit',async event=>{
    event.preventDefault();
    if(await action('SET_MODEL_API',{provider:provider.value,key:key.value.trim()})){
      key.value='';
      closeModal();
      notice(state.modelApi.nextGame?'已保存，下局生效':'已保存');
    }
  });
  showModal('MODEL_API','AI 接入',form,'',true);
  key.focus();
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
  appendButton(row,'确认',()=>action('RESTART'),{class:'primary'});
  c.append(row);showModal('RESTART','确认重新开局？',c,'RESTART GAME',true);
}
function phaseTitle(){
  const round=state.round||1,leader=getPlayer(state.leader);
  switch(state.phase){
    case 'LOBBY':return ['议会尚未开始','你将与五名具有独立决策能力的 AI 一起揭示王国的命运。'];
    case 'DRAW':return ['抽牌',''];
    case 'INTEL':return ['身份揭晓',''];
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
function selectPhysicalCard(grid, selectedCard, confirm){
  for(const card of grid.querySelectorAll('.physical-card')){
    const picked=card===selectedCard;
    card.classList.toggle('picked',picked);
    card.setAttribute('aria-pressed',String(picked));
  }
  delete confirm.dataset.lock;
  confirm.disabled=busy;
}
function renderAction(){
  const panel=$('#action-panel');panel.replaceChildren();
  panel.classList.remove('table-wait');
  panel.classList.toggle('card-hand',state.phase==='VOTE'||state.phase==='QUEST');
  if(phaseIntro)return;
  if(automaticError){
    panel.append(heading('圆桌暂时停下'),para('重新连接后从当前进度继续。'));
    appendButton(panel,'重新连接',async(event)=>{
      event.currentTarget.disabled=true;
      automaticError=false;
      if(!(await reload())){automaticError=true;renderAction();}
    },{class:'primary'});
    return;
  }
  if(state.phase==='LOBBY'){
    panel.append(heading('烛火议会'));
    appendButton(panel,'入席',()=>action('START'),{class:'primary'});
  } else if(state.phase==='DISCUSSION') {
    const humanLeader=state.leader===1;
    const remaining=Number(state.speakingRemaining||0);
    const stage=state.speakingStage||'MAIN';
    if(state.awaitingProposal){
      panel.append(heading('选出初步队伍'));
      appendTeamPicker(panel);
      appendButton(panel,'确认',()=>submitTeam(),{class:'primary',disabled:selected.size!==state.teamSize});
      return;
    }
    if(state.humanTurn){
      panel.append(heading(stage==='REPLY'?'轮到你回应':'轮到你发言'));
      if(stage==='REPLY'&&state.replyTrigger)panel.append(para(state.replyTrigger,'notice'));
      appendSpeechForm(panel,stage==='REPLY'?'写下你的回应':'说说你怎么看这支队伍');
    }else if(remaining>0){
      appendAutomaticStatus(panel,'');
    }else if(humanLeader){
      panel.append(heading('确认最终队伍'));
      appendTeamPicker(panel);
      const reason=node('input',{class:'text-input'});reason.type='text';reason.maxLength=40;
      reason.placeholder='可选：给大家一句理由（40 字以内）';reason.value=reasonDraft;
      reason.addEventListener('input',()=>{reasonDraft=reason.value;});
      panel.append(reason);
      appendButton(panel,'确认',()=>{
        const payload={team:[...selected].sort((a,b)=>a-b).join(',')};
        if(reasonDraft.trim())payload.reason=reasonDraft.trim();
        action('OPEN_VOTE',payload);
      },{class:'primary',disabled:selected.size!==state.teamSize});
    }else{
      appendAutomaticStatus(panel,getPlayer(state.leader).name+'正在复核队伍');
    }
  } else if(state.phase==='VOTE'){
    const grid=node('div',{class:'btn-grid vote-select'});
    const yes=node('button',{class:'btn physical-card '+(voteChoice===true?'picked':'')});yes.type='button';
    yes.append(asset(VOTE_CARD_YES,''),node('span',{class:'card-label',text:'赞成'}));yes.setAttribute('aria-label','赞成');yes.setAttribute('aria-pressed',String(voteChoice===true));yes.onclick=()=>{voteChoice=true;selectPhysicalCard(grid,yes,confirm);};
    const no=node('button',{class:'btn physical-card '+(voteChoice===false?'picked':'')});no.type='button';
    no.append(asset(VOTE_CARD_NO,''),node('span',{class:'card-label',text:'反对'}));no.setAttribute('aria-label','反对');no.setAttribute('aria-pressed',String(voteChoice===false));no.onclick=()=>{voteChoice=false;selectPhysicalCard(grid,no,confirm);};
    grid.append(yes,no);panel.append(grid);
    const confirm=appendButton(panel,'确认',
      ()=>action('VOTE',{approve:String(voteChoice)}),{class:'primary',disabled:voteChoice===null});
  } else if(state.phase==='VOTE_REVEAL'){
    const yes=Object.values(state.votes||{}).filter(Boolean).length;
    const result=state.approved?'队伍通过':state.attempt===5?'五次提名失败':'队伍未通过';
    appendAutomaticStatus(panel,`${result} · ${yes} 赞成 ${6-yes} 反对`);
  } else if(state.phase==='QUEST'){
    const grid=node('div',{class:'btn-grid quest-select'});
    for(const fail of [false,true]){
      const locked=fail && state.selfFaction!=='EVIL';
      const label=fail?'失败':'成功';
      const card=node('button',{class:'btn physical-card quest-card'+(questChoice===fail?' picked':'')+(locked?' sealed':'')});
      card.type='button';card.disabled=locked;
      if(locked)card.dataset.lock='true';
      card.setAttribute('aria-label',label);
      card.setAttribute('aria-pressed',String(questChoice===fail));
      card.append(asset(fail?QUEST_CARD_NO:QUEST_CARD_YES,''),node('span',{class:'card-label',text:label}));
      card.onclick=()=>{questChoice=fail;selectPhysicalCard(grid,card,confirm);};grid.append(card);
    }
    panel.append(grid);
    const confirm=appendButton(panel,'确认',
      ()=>action('MISSION',{fail:String(questChoice)}),{class:'primary',disabled:questChoice===null});
  } else if(state.phase==='ASSASSINATE'){
    const remaining=Number(state.speakingRemaining||0);
    if(state.humanTurn){
      panel.append(heading('商讨刺杀'));
      appendSpeechForm(panel,'我觉得梅林是…');
    }else if(remaining>0){
      appendAutomaticStatus(panel,'');
    }else if(state.selfRole==='ASSASSIN'){
      panel.append(heading('指认梅林'));
      const grid=node('div',{class:'team-picks assassin-picks'});
      for(let id=2;id<=6;id++){
        if((state.knownAllySeats||[]).includes(id))continue;
        const b=node('button',{class:'team-pick'+(assassinTarget===id?' selected':''),text:`${id} · ${getPlayer(id).name}`});
        b.type='button';b.onclick=()=>{assassinTarget=id;renderAction();renderActorState();};grid.append(b);
      }
      panel.append(grid);
      if(assassinTarget)appendButton(panel,'确认',()=>action('ASSASSINATE',{target:String(assassinTarget)}),{class:'primary danger'});
    }else{
      appendAutomaticStatus(panel,`刺客 ${getPlayer(state.assassinSeat).name} 正在选人`);
    }
  } else if(state.phase==='FINISHED'){
    panel.append(heading(state.winner==='GOOD'?'正义阵营获胜':'邪恶阵营获胜'));
    panel.append(para(state.ending));
    appendButton(panel,'再开一局',()=>action('START'),{class:'primary'});
  }
}
function appendSpeechForm(panel,placeholder){
  const form=node('form',{class:'speak-form'});
  const input=node('input',{class:'text-input'});input.type='text';
  input.placeholder=placeholder;input.maxLength=speechMax();input.required=true;
  input.setAttribute('aria-label',placeholder);
  input.value=speechDraft;
  const sayButton=node('button',{class:'btn primary',text:'发言'});sayButton.type='submit';
  const counter=para('','speech-count');
  const updateDraft=()=>{
    speechDraft=input.value;
    counter.hidden=!input.value.length;
    counter.textContent=`${input.value.length} / ${speechMax()} 字`;
    if(input.value.trim())delete sayButton.dataset.lock;else sayButton.dataset.lock='true';
    sayButton.disabled=busy||Boolean(sayButton.dataset.lock);
  };
  input.addEventListener('input',updateDraft);
  updateDraft();
  form.append(input,sayButton);
  form.addEventListener('submit',e=>{e.preventDefault();const t=input.value.trim();if(t){action('SAY',{text:t});}});
  panel.append(form);
  const pass=node('button',{class:'link-action',text:'这次不说了'});
  pass.type='button';pass.onclick=()=>action('PASS');
  panel.append(node('div',{class:'speech-tools'},[pass,counter]));
}
function appendTeamPicker(panel){
  panel.append(para(`点击姓名选人 · ${selected.size}/${state.teamSize}`,'team-instruction'));
  const pickList=node('details',{class:'seat-pick-fallback'});
  pickList.open=pickListOpen;
  pickList.addEventListener('toggle',()=>{if(pickList.isConnected)pickListOpen=pickList.open;});
  pickList.append(node('summary',{text:'队员名单'}));
  const grid=node('div',{class:'team-picks'});
  for(let id=1;id<=6;id++){
    const name=getPlayer(id).name;
    const btn=node('button',{class:'team-pick'+(selected.has(id)?' selected':''),text:id===1?'1 · 我':`${id} · ${name}`});
    btn.type='button';btn.addEventListener('click',()=>togglePick(id));grid.append(btn);
  }
  pickList.append(grid);panel.append(pickList);
}
function togglePick(id){
  if(busy)return;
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
  const count=$('.team-instruction');if(count)count.textContent=`点击姓名选人 · ${selected.size}/${state.teamSize}`;
  const selfBtn=$('#self-seat-pick');if(selfBtn){selfBtn.classList.toggle('selected',selected.has(1));selfBtn.setAttribute('aria-pressed',String(selected.has(1)));selfBtn.textContent=selected.has(1)?'✓ 我已入队':'＋ 我 · 张仁祥';}
  // Reconstruct only contextual actions, never touch the dialogue state.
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
    const emblem=asset(result?.success?QUEST_SHIELD_GOLD:QUEST_SHIELD_DARK,'','quest-emblem');
    const num=node('span',{class:'quest-number',text:ordinal[i-1]});
    const size=node('span',{class:'quest-required',text:`${sizes[i-1]}人`});
    cell.append(num,emblem,size);
    if(result?.fails)cell.setAttribute('title',title+`，${result.fails} 张失败卡`);
    if(!result&&i===state.round&&!['LOBBY','DRAW','INTEL'].includes(state.phase))cell.setAttribute('aria-current','step');
    root.append(cell);
  }
}

function renderLog(){
  const root=$('#dialogue-list'),jump=$('#log-latest');
  const view=`${state.session}:${fullLog?logFilter:'RECENT'}`;
  const revision=`${view}:${state.timeline.length}`;
  if(root.dataset.revision===revision)return;
  const sameView=root.dataset.view===view;
  const previousTop=root.scrollTop;
  if(!sameView)logFollows=true;
  root.dataset.view=view;root.dataset.revision=revision;
  jump.hidden=true;
  root.replaceChildren();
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
  }
  const entries=[];
  let speechIndex=0;
  for(const text of state.timeline||[]){
    const message=/^#\d+ [^：]+：/.test(text)?state.messages[speechIndex++]:null;
    if(message){
      if(!fullLog||logFilter!=='EVENT')entries.push({message,text:message.text});
      continue;
    }
    const kind=text.startsWith('终局：')?'finish':
      /邪恶阵营亮明身份|第5次提名|任务：黑色圣杯/.test(text)?'danger':
      /任务：黄金圣杯/.test(text)?'success':'';
    if(fullLog?logFilter!=='SPEECH':kind)entries.push({kind,text});
  }
  if(!entries.length){root.append(para('暂无公开记录','empty'));return;}
  for(const entry of fullLog?entries:entries.slice(-8)){
    const block=node('div',{class:'dialogue'+(entry.message?(entry.message.seat===1?' mine':''):' event-entry')});
    if(entry.message){
      const {id,seat,name}=entry.message;
      block.dataset.message=String(id);
      block.append(node('b',{text:`#${seat} ${name}`}));
    }else if(entry.kind){
      block.dataset.kind=entry.kind;
      block.append(node('b',{text:entry.kind==='finish'?'终局':entry.text.includes('任务：')?'任务揭晓':'关键事件'}));
    }
    block.append(para(entry.text));
    root.append(block);
  }
  if(logFollows){
    root.scrollTop=previousTop;
    scrollLogToLatest(sameView);
  }else{
    root.scrollTop=previousTop;
    jump.hidden=false;
  }
}
function renderTableBrief(){
  const brief=$('#table-brief');
  brief.hidden=['LOBBY','DRAW','INTEL','VOTE_REVEAL','QUEST_REVEAL','FINISHED'].includes(state.phase);
  if(brief.hidden)return;
  const team=(state.team||[]).map(id=>id===1?'你':getPlayer(id).name).join('、');
  let title=state.leader===1?'你是队长':getPlayer(state.leader).name+' 担任队长';
  let detail=team?(state.phase==='DISCUSSION'?'提名 ':'队伍 ')+team:`待选 ${state.teamSize} 人`;
  let tone='';
  if(state.phase==='VOTE'){
    title=state.attempt===5?'最后一次提名':'';
    if(state.attempt===5)tone='danger';
  }else if(state.phase==='QUEST'){
    title='';
  }else if(state.phase==='ASSASSINATE'){
    title='';
    const [morgana,assassin]=state.evilSeats;
    detail=`莫甘娜 ${getPlayer(morgana).name} · 刺客 ${getPlayer(assassin).name}`;
    tone='danger';
  }else if(state.attempt===5){
    detail='最后一次提名 · '+detail;
    tone='danger';
  }
  const key=JSON.stringify([title,detail,tone]);
  if(brief.dataset.summary===key)return;
  brief.dataset.summary=key;brief.dataset.tone=tone;
  brief.replaceChildren();
  if(title)brief.append(node('strong',{text:title}));
  if(detail)brief.append(node('span',{text:detail}));
}

function clearPhaseIntro(){
  if(!phaseIntro)return;
  const {movement,shade,light}=phaseIntro;
  phaseIntro=null;
  movement.cancel();
  shade.cancel();
  light.cancel();
  $('#phase-intro').hidden=true;
  document.body.classList.remove('phase-arriving');
  $('#app').inert=false;
}

function finishPhaseIntro(){
  if(!phaseIntro)return;
  clearPhaseIntro();
  renderAction();
  renderLog();
  renderActorState();
  renderButtonsEnabled();
  startAutoPlay();
}

function playPhaseIntro(previousPhase){
  if(previousPhase===state.phase)return;
  clearPhaseIntro();
  if(!previousPhase||!phaseIntroPhases.has(state.phase)||!phaseIntroMotion.matches||activeModal||document.hidden)return;
  const label=$('#phase-name');
  const destination=label.getBoundingClientRect();
  if(!destination.width||!destination.height)return;

  const overlay=$('#phase-intro');
  const title=$('.phase-intro-title');
  title.textContent=label.textContent;
  overlay.hidden=false;
  const origin=title.getBoundingClientRect();
  const x=destination.x+destination.width/2-origin.x-origin.width/2;
  const y=destination.y+destination.height/2-origin.y-origin.height/2;
  const scaleX=destination.width/origin.width;
  const scaleY=destination.height/origin.height;
  const timing={duration:1080,fill:'both'};
  const movement=title.animate([
    {offset:0,opacity:0,transform:'translate3d(0,6px,0) scale(1,1)',easing:'ease-out'},
    {offset:.16,opacity:1,transform:'translate3d(0,0,0) scale(1,1)'},
    {offset:.44,opacity:1,transform:'translate3d(0,0,0) scale(1,1)',easing:'cubic-bezier(.36,.15,.34,1)'},
    {offset:1,opacity:1,transform:`translate3d(${x}px,${y}px,0) scale(${scaleX},${scaleY})`}
  ],timing);
  const shade=$('.phase-intro-shade').animate([
    {offset:0,opacity:0},
    {offset:.16,opacity:1},
    {offset:.44,opacity:1,easing:'ease-out'},
    {offset:.72,opacity:0},
    {offset:1,opacity:0}
  ],timing);
  const light=$('.phase-intro-light').animate([
    {offset:0,opacity:0,transform:'scale(.68,.79)',easing:'ease-out'},
    {offset:.27,opacity:1,transform:'scale(1)'},
    {offset:.44,opacity:.84,transform:'scale(1.05,1.02)',easing:'ease-out'},
    {offset:.7,opacity:0,transform:'translateY(-8px) scale(1.13,1.08)'},
    {offset:1,opacity:0,transform:'translateY(-8px) scale(1.13,1.08)'}
  ],timing);
  const intro={movement,shade,light};
  phaseIntro=intro;
  document.body.classList.add('phase-arriving');
  $('#app').inert=true;
  movement.finished.then(()=>{if(phaseIntro===intro)finishPhaseIntro();},()=>{});
}

function render(){
  if(!state)return;
  const phaseKey=`${state.session||0}:${state.phase}:${state.round||0}:${state.attempt||0}`;
  if(phaseKey!==currentPhaseKey){
    // Never retain a stale team across proposals or game restarts.
    SpeechBubbleManager.clear();
    selected.clear();speechDraft='';pickListOpen=false;questChoice=null;assassinTarget=0;
    speechCueSeat=0;pendingSpeakerId=0;clearTimeout(speechCueTimer);
    currentPhaseKey=phaseKey;
  }
  if(state.phase==='DISCUSSION'&&state.leader===1&&state.speakingStage==='DONE'&&reviewKey!==phaseKey){
    selected=new Set(state.team);
    reviewKey=phaseKey;
  }
  const previousPhase=document.body.dataset.phase;
  document.body.dataset.phase=state.phase;
  const questReveal=state.phase==='QUEST_REVEAL';
  const fails=state.questFails||0;
  if(questReveal)document.body.dataset.questOutcome=fails?'failure':'success';
  else delete document.body.dataset.questOutcome;
  const phaseLabel=$('#phase-name');
  const phaseName=questReveal?(fails?'任务失败':'任务成功'):(phaseNames[state.phase]||state.phase);
  if(phaseLabel.textContent!==phaseName)phaseLabel.textContent=phaseName;
  const retry=['DISCUSSION','VOTE','VOTE_REVEAL'].includes(state.phase)&&state.attempt>1;
  const roundLabel=$('#round-name');
  if(questReveal)roundLabel.textContent=fails?`${fails} 张失败卡`:'';
  else roundLabel.textContent=['LOBBY','DRAW','INTEL'].includes(state.phase)?'':
    `第 ${state.round} 轮${retry?` · 第 ${state.attempt} 次提名`:''}`;
  $('.topbar .separator').hidden=!roundLabel.textContent;
  const [title,desc]=phaseTitle();
  $('#panel-title').textContent=title;
  $('#panel-subtitle').textContent=desc;

  $('#phase-hint').textContent=desc;

  const me=Boolean(state.selfRole);
  $('#identity-mini').hidden=!me;
  if(me){$('#mini-role-card').src=privacyHidden?CARD_BACK:state.selfCard;$('#mini-role-name').textContent=privacyHidden?'身份已遮蔽':state.selfRoleName;$('#identity-mini').classList.toggle('privacy-hidden',privacyHidden);$('#privacy-eye-icon').src=privacyHidden?'/assets/icons/eye-off.svg':'/assets/icons/eye.svg';}
  renderQuests();renderTableBrief();
  playPhaseIntro(previousPhase);
  renderAction();
  if(!phaseIntro)renderLog();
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
    if(visible){
      humanVote.querySelector('img').src=state.votes['1']?MOON_YES:MOON_NO;
      humanVote.querySelector('span').textContent=state.votes['1']?'你投了赞成':'你投了反对';
    }}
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
$('#model-api-open').addEventListener('click',renderModelApi);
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


async function returnIdentityCard(){
  const source=$('.identity-portrait .identity-face');
  const target=$('#mini-role-card');
  const from=source.getBoundingClientRect(),to=target.getBoundingClientRect();
  if(!from.width||!to.width)return;
  const flying=source.cloneNode();
  flying.className='flying-role-card';
  Object.assign(flying.style,{left:from.left+'px',top:from.top+'px',width:from.width+'px',height:from.height+'px'});
  document.body.append(flying);
  $('#overlay').classList.add('card-returning');
  try{
    await flying.animate([
      {transform:'translate3d(0,0,0) scale(1)'},
      {transform:`translate3d(${to.left-from.left}px,${to.top-from.top}px,0) scale(${to.width/from.width},${to.height/from.height})`}
    ],{duration:280,easing:'cubic-bezier(.22,1,.36,1)',fill:'forwards'}).finished;
  }catch{}finally{
    $('#overlay').classList.add('card-returned');
    flying.remove();
  }
}
async function finishIntel(){
  const portrait=$('.identity-portrait');
  if(busy||closingIntel||activeModal!=='INTEL'||portrait.disabled)return;
  closingIntel=true;
  const transition=identityMotion.matches?returnIdentityCard():undefined;
  try{
    await action('CONTINUE',{},transition);
  }finally{
    if(transition)await transition;
    closingIntel=false;
    $('#overlay').classList.remove('card-returning','card-returned');
    if(activeModal==='INTEL')portrait.focus({preventScroll:true});
  }
}
$('#modal-close').addEventListener('click',closeModal);
$('#overlay').addEventListener('click',finishIntel);
function scrollLogToLatest(smooth=true){
  const log=$('#dialogue-list');
  logFollows=true;
  logScrolling=log.scrollHeight-log.clientHeight-log.scrollTop>=8;
  log.scrollTo({top:log.scrollHeight,behavior:smooth&&!matchMedia('(prefers-reduced-motion: reduce)').matches?'smooth':'instant'});
  $('#log-latest').hidden=true;
}
$('#log-latest').addEventListener('click',()=>scrollLogToLatest());
for(const event of ['wheel','touchmove','pointerdown','keydown']){
  $('#dialogue-list').addEventListener(event,()=>{logScrolling=false;},{passive:true});
}
$('#dialogue-list').addEventListener('scroll',event=>{
  const log=event.currentTarget;
  if(log.scrollHeight-log.clientHeight-log.scrollTop<8){
    logFollows=true;
    logScrolling=false;
  }else if(!logScrolling)logFollows=false;
  $('#log-latest').hidden=logFollows;
});
$('#show-log').addEventListener('click',()=>{
  fullLog=!fullLog;
  $('.dialogue-panel').classList.toggle('expanded',fullLog);
  $('#show-log').textContent=fullLog?'收起':'阅读';
  renderLog();
});
document.addEventListener('keydown',e=>{
  if(phaseIntro)return;
  if(e.key==='Escape'&&activeModal==='MODEL_API'){closeModal();return;}
  if(e.key==='Tab'&&['DRAW','INTEL'].includes(activeModal)){
    const controls=$$('#overlay button:not([hidden]):not(:disabled)');
    const index=controls.indexOf(document.activeElement);
    if(!controls.length||index<0||e.shiftKey&&index===0||!e.shiftKey&&index===controls.length-1){
      e.preventDefault();
      controls[e.shiftKey?controls.length-1:0]?.focus();
    }
    return;
  }
  if(e.key==='Escape'&&activeModal==='INTEL'){e.preventDefault();finishIntel();return;}
  if(e.key==='Escape'&&fullLog){fullLog=false;$('.dialogue-panel').classList.remove('expanded');$('#show-log').textContent='阅读';renderLog();}
  else if(e.key.toLowerCase()==='h'&&!['INPUT','TEXTAREA'].includes(document.activeElement?.tagName)){
    document.body.classList.toggle('cinematic-view');
    notice(document.body.classList.contains('cinematic-view')?'已隐藏界面 · 按 H 恢复':'已恢复游戏界面');
  }
});
$$('.seat-marker').forEach(b=>b.addEventListener('click',()=>togglePick(Number(b.dataset.seat))));
$('#self-seat-pick').addEventListener('click',()=>togglePick(1));
window.addEventListener('resize',finishPhaseIntro);
phaseIntroMotion.addEventListener('change',finishPhaseIntro);
reload();
