'use strict';

const BOOK_TEXT_FONT = '"Noto Serif SC", "Noto Serif CJK SC", STSong, SimSun, serif';
const BOOK_TITLE_FONT = 'KaiTi, STKaiti, ' + BOOK_TEXT_FONT;
const BOOK_WORD_BREAKS = typeof Intl.Segmenter === 'function'
  ? new Intl.Segmenter('zh-CN', {granularity: 'word'})
  : null;

const BOOK_PAGES = {
  'royal-open-intro.png': [
    { illustration: [.16, .03, .38, .87] },
    { title: '阿瓦隆', subtitle: '烛火议会', entries: [
      ['', '六人围坐，四人为正义，两人为邪恶。身份保密，不同身份开局会获得不同线索。'],
      ['', '听发言，查票型，看任务结果。正义要完成三次任务，也要保护梅林不被刺客识破。']
    ]}
  ],
  'royal-open-rules.png': [
    { title: '游戏规则', compact: true, entries: [
      ['提名', '队长先公布名单。五轮出征人数依次为 2、3、4、3、4。'],
      ['讨论', '队长下家先说，队长最后说。发言后被点名，可回应一次。'],
      ['复核', '队长听完讨论后，可维持或修改名单。'],
      ['公投', '秘密投票，随后公开票型。至少四票赞成才通过。']
    ]},
    { illustration: [.585, .075, .36, .78], caption: '队伍被否决后换队长。同一轮连续五次否决，邪恶获胜。' }
  ],
  'royal-open-roles.png': [
    { title: '正义阵营', entries: [
      ['梅林', '知道哪两席属于邪恶，分不清谁是刺客、谁是莫甘娜。'],
      ['派西维尔', '看到梅林与莫甘娜两位候选人，分不清谁是真梅林。'],
      ['亚瑟忠臣 · 两人', '开局没有额外身份情报，凭公开发言、票型和任务结果推理。']
    ]},
    { title: '邪恶阵营', entries: [
      ['莫甘娜', '认识刺客。在派西维尔眼中，她也像梅林。'],
      ['刺客', '认识莫甘娜。正义完成三次任务后，负责指认梅林。']
    ]}
  ],
  'royal-open-quests.png': [
    { title: '圣杯任务', entries: [
      ['秘密出牌', '出征成员秘密出牌。正义只能出成功卡，邪恶也可出失败卡。'],
      ['任务结算', '出现一张失败卡，任务就失败。桌上只公布失败卡数量，出牌人保密。']
    ]},
    { title: '胜负条件', entries: [
      ['邪恶直接获胜', '三次任务失败，或同一轮的五次提名全部被否决。'],
      ['正义三次成功', '莫甘娜与刺客亮明身份并公开商讨，随后由刺客指认一人。'],
      ['最终结果', '指中梅林，邪恶获胜。指错，正义获胜。']
    ]}
  ]
};

function writeBookParagraph(ctx, text, x, y, width, lineHeight = 24) {
  let line = '';
  const parts = text.match(/\d+(?:、\d+)*|[^\d]+/gu) || [];
  const words = [];
  for (const part of parts) {
    const tokens = /^\d/u.test(part) ? [part] : BOOK_WORD_BREAKS
      ? Array.from(BOOK_WORD_BREAKS.segment(part), word => word.segment)
      : [...part];
    for (const token of tokens) {
      if (words.length && /^[，。！？、；：）”」』]/u.test(token)) {
        words[words.length - 1] += token;
      } else {
        words.push(token);
      }
    }
  }
  for (const word of words) {
    if (line && ctx.measureText(line + word).width > width) {
      ctx.fillText(line, x, y);
      y += lineHeight;
      line = '';
    }
    if (!line && !word.trim()) continue;
    line += word;
  }
  if (line) ctx.fillText(line, x, y);
  return y + lineHeight;
}

function paintBookContents(ctx, image, key, width, height) {
  const pages = BOOK_PAGES[key];
  for (const [index, page] of pages.entries()) {
    const left = (index ? CANON.spine : CANON.left) * width;
    const right = (index ? CANON.right : CANON.spine) * width;
    const x = left + 30, textWidth = right - left - 62;
    ctx.save();
    traceCanonPaperClip(ctx, width, height, index ? 1 : -1);
    ctx.clip();
    const paper = ctx.createLinearGradient(left, 0, right, 0);
    paper.addColorStop(0, index ? '#cdb58e' : '#d9c4a0');
    paper.addColorStop(.17, '#e7d5b2');
    paper.addColorStop(.74, '#eddfc1');
    paper.addColorStop(1, index ? '#d5bd94' : '#ccb28b');
    ctx.fillStyle = paper;
    ctx.fillRect(left, 0, right - left, height);
    const age = ctx.createLinearGradient(0, 0, 0, height);
    age.addColorStop(0, '#8a633e26');
    age.addColorStop(.16, '#8a633e00');
    age.addColorStop(.78, '#8a633e00');
    age.addColorStop(1, '#8a633e2c');
    ctx.fillStyle = age;
    ctx.fillRect(left, 0, right - left, height);
    ctx.strokeStyle = '#9f815678';
    ctx.strokeRect(left + 14, 29, right - left - 28, height - 76);

    if (page.illustration) {
      const [sx, sy, sw, sh] = page.illustration;
      const artHeight = page.caption ? 278 : 352;
      ctx.drawImage(image, sx * image.naturalWidth, sy * image.naturalHeight,
        sw * image.naturalWidth, sh * image.naturalHeight, left + 21, 39, right - left - 42, artHeight);
      if (page.caption) {
        ctx.fillStyle = '#352719';
        ctx.font = '18px ' + BOOK_TEXT_FONT;
        writeBookParagraph(ctx, page.caption, x, 348, textWidth);
      }
    } else {
      ctx.fillStyle = '#342316';
      ctx.font = '700 37px ' + BOOK_TITLE_FONT;
      ctx.letterSpacing = '2px';
      ctx.fillText(page.title, x, 83);
      ctx.letterSpacing = '0px';
      ctx.strokeStyle = '#947246';
      ctx.beginPath();
      ctx.moveTo(x, 99);
      ctx.lineTo(right - 32, 99);
      ctx.stroke();
      let y = page.compact ? 125 : 132;
      if (page.subtitle) {
        ctx.font = '600 23px ' + BOOK_TITLE_FONT;
        ctx.fillText(page.subtitle, x, y);
        y += 40;
      }
      for (const [heading, body] of page.entries) {
        if (heading) {
          ctx.fillStyle = '#6a3e27';
          ctx.font = '650 18px ' + BOOK_TEXT_FONT;
          ctx.fillText(heading, x, y);
          y += page.compact ? 22 : 25;
        }
        ctx.fillStyle = '#302418';
        ctx.font = '500 18px ' + BOOK_TEXT_FONT;
        y = writeBookParagraph(ctx, body, x, y, textWidth, page.compact ? 21 : 24) + (page.compact ? 6 : 11);
      }
    }
    ctx.restore();
  }
}
