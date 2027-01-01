'use strict';
/* 手机竖屏适配检查（v1.0.49）：小屏/大屏/安全区逐尺寸截图 + 溢出断言，锁定竖屏不测平板折叠横屏。
   运行：node ~/workspace/jigong-apk/tests/responsive-check.js */
let chromium;
try { ({ chromium } = require('/tmp/pwtest/node_modules/playwright')); }
catch (e) { ({ chromium } = require('/tmp/pwtest/node_modules/playwright-core')); }
const fs = require('fs'); const path = require('path'); const assert = require('assert');
function chromeExe() {
  const base = require('os').homedir() + '/.cache/ms-playwright';
  try { for (const d of fs.readdirSync(base).sort().reverse())
    for (const rel of ['chrome-headless-shell-linux64/chrome-headless-shell','chrome-linux/chrome','chrome-linux64/chrome']) {
      const f = base + '/' + d + '/' + rel; if (fs.existsSync(f)) return f; } } catch (e) {}
  return undefined;
}
const HOME = process.env.HOME;
const URL = 'file://' + path.join(HOME, 'workspace/jigong-apk/www/index.html');
const DIR = path.join(HOME, 'workspace/jigong-apk');
let checks = 0;
function ok(c, m) { assert.ok(c, m); checks++; console.log('  ok -', m); }

/* 机型矩阵：[名, 宽, 高, 安全区注入(top,bottom,left,right)] */
const DEVICES = [
  ['320x568-tiny', 320, 568, null],
  ['360x640-small', 360, 640, null],
  ['375x667-se', 375, 667, null],
  ['390x844-iphone', 390, 844, [47, 34, 0, 0]],
  ['412x915-android', 412, 915, null],
  ['430x932-promax', 430, 932, [59, 34, 0, 0]],
];

(async () => {
  const browser = await chromium.launch({ executablePath: chromeExe(), args: ['--no-sandbox'] });
  for (const [name, w, h, safe] of DEVICES) {
    const page = await browser.newPage({ viewport: { width: w, height: h }, deviceScaleFactor: 1 });
    const errors = [];
    page.on('pageerror', e => errors.push(String(e)));
    await page.addInitScript(() => {
      const RealDate = Date, base = new RealDate(2027, 0, 15, 12, 0, 0).getTime(), start = RealDate.now();
      class FakeDate extends RealDate {
        constructor(...a) { super(...(a.length ? a : [base + (RealDate.now() - start)])); }
        static now() { return base + (RealDate.now() - start); }
      }
      window.Date = FakeDate;
      localStorage.setItem('jigong_notice_agreed_v1', '1');
    });
    await page.route('https://api.github.com/**', r => r.fulfill({ status: 200, contentType: 'application/json', body: '{"tag_name":"v0.0.1","assets":[]}' }));
    await page.goto(URL);
    await page.waitForTimeout(300);
    if (safe) await page.evaluate(([t, b, l, r]) => {
      const s = document.documentElement.style;
      s.setProperty('--safe-top', t + 'px'); s.setProperty('--safe-bottom', b + 'px');
      s.setProperty('--safe-left', l + 'px'); s.setProperty('--safe-right', r + 'px');
    }, safe);
    /* 关启动动画等其淡出，避免遮挡截图 */
    await page.waitForFunction(() => window.__splashDone === true, null, { timeout: 5000 }).catch(() => {});
    await page.waitForTimeout(200);

    async function probe(label, shot) {
      const g = await page.evaluate(() => {
        const iw = window.innerWidth, ih = window.innerHeight;
        const bad = [];
        document.querySelectorAll('body *').forEach(el => {
          const r = el.getBoundingClientRect();
          if (!r.width || !r.height) return;
          const cs = getComputedStyle(el);
          if (cs.visibility === 'hidden' || cs.display === 'none' || +cs.opacity === 0) return;
          if (el.closest('#splash')) return;
          /* 横向越界（容忍 1px 舍入；透镜克隆层在 overflow hidden 内除外） */
          if ((r.right > iw + 1 || r.left < -1) && !el.closest('.tab-lens,.lens-clone')) {
            let p = el.parentElement, clipped = false;
            while (p && p !== document.body) { const o = getComputedStyle(p).overflowX;
              if (o === 'hidden' || o === 'auto' || o === 'scroll') { clipped = true; break; } p = p.parentElement; }
            if (!clipped) bad.push(el.tagName + '.' + (el.className.baseVal !== undefined ? '' : String(el.className).split(' ')[0])
              + ' [' + Math.round(r.left) + '..' + Math.round(r.right) + '] ' + (el.textContent || '').trim().slice(0, 18));
          }
        });
        const tb = document.getElementById('tabbar');
        const tbr = tb ? tb.getBoundingClientRect() : null;
        return { sw: document.documentElement.scrollWidth, iw, ih, bad: bad.slice(0, 6),
          tabBottom: tbr ? Math.round(ih - tbr.bottom) : null,
          tabW: tbr ? Math.round(tbr.width) : null };
      });
      ok(g.sw <= g.iw + 1, name + ' ' + label + ' 无横向滚动 ' + g.sw + '<=' + g.iw);
      ok(g.bad.length === 0, name + ' ' + label + ' 无元素越界 ' + JSON.stringify(g.bad));
      if (shot) await page.screenshot({ path: path.join(DIR, 'screenshot-93-' + name + '-' + label + '.png') });
      return g;
    }

    const cal = await probe('calendar', true);
    if (name === '430x932-promax') {
      const g = await page.evaluate(() => {
        const badge = document.querySelector('.ind-badge').getBoundingClientRect();
        const btn = document.querySelector('.ind-row .share-btn').getBoundingClientRect();
        const hazard = document.querySelector('.ind-head .hazard').getBoundingClientRect();
        return { badgeTop: Math.round(badge.top), btnTop: Math.round(btn.top), hazardTop: Math.round(hazard.top) };
      });
      ok(g.hazardTop >= 59 && g.badgeTop >= 59 && g.btnTop >= 59,
        '430x932 竖屏灵动岛安全区避让 ' + JSON.stringify(g));
      const lr = await page.evaluate(() => {
        const lunars = [...document.querySelectorAll('#page .cal-day .lunar')].map(e => e.textContent.trim());
        const today = document.querySelector('#page .cal-day.today');
        const el = document.createElement('span'); el.className = 'mark rest'; el.textContent = '休';
        today.appendChild(el); const c = getComputedStyle(el).color; el.remove();
        return { lunarOk: lunars.length > 0 && lunars.every(t => t.length > 0), sample: lunars.slice(0,3), restColor: c };
      });
      ok(lr.lunarOk, '430x932 日历农历小字齐全 ' + JSON.stringify(lr.sample));
      ok(lr.restColor === 'rgb(255, 46, 46)', '今天格休字红色 ' + lr.restColor);
    }
    /* 底栏在视口内且贴近底部（安全区之上） */
    ok(cal.tabBottom !== null && cal.tabBottom >= 0 && cal.tabBottom <= 60,
      name + ' 底栏贴底 tabBottom=' + cal.tabBottom);
    if (w === 412 || w === 430) {
      const init = await page.evaluate(() => {
        const p = document.getElementById('page');
        const grid = document.querySelector('.ind-cal .cal-grid').getBoundingClientRect();
        const tab = document.getElementById('tabbar').getBoundingClientRect();
        return { scrollTop: p.scrollTop, gridBottom: Math.round(grid.bottom),
          tabTop: Math.round(tab.top), gap: Math.round(tab.top - grid.bottom) };
      });
      ok(init.scrollTop === 0 && init.gap >= 24,
        name + ' 日历初始不滑动最后一行完整显示 gap=' + init.gap + ' ' + JSON.stringify(init));
    }
    /* 统计 / 项目 / 我的 逐页 */
    for (const [label, txt] of [['stats', '统计'], ['projects', '项目'], ['mine', '我的']]) {
      await page.evaluate(t => {
        const b = [...document.querySelectorAll('#tabbar .tab-btn')].find(x => x.textContent.includes(t));
        if (b) b.click();
      }, txt);
      await page.waitForTimeout(450);
      await probe(label, true); /* v1.0.50 统计/项目逐尺寸截图肉眼核对 */
      if (label === 'mine') {
        const t = await page.evaluate(() => {
          const el = document.querySelector('.ind-title');
          const pg = document.getElementById('page');
          return { th: el ? Math.round(el.getBoundingClientRect().height) : -1,
                   pw: Math.round(pg.getBoundingClientRect().width) };
        });
        ok(t.th > 0 && t.th <= 30, name + ' 我的页主题设置单行不竖排 h=' + t.th);
        if (w >= 600) ok(t.pw >= 600, name + ' 折叠/平板内容加宽 pw=' + t.pw);
      }
    }
    /* 记工表单（overlay） */
    await page.evaluate(() => { const b = document.querySelector('#tabbar .plus'); if (b) b.click(); });
    await page.waitForTimeout(350);
    await probe('quickadd', false);
    await page.evaluate(() => { const b = document.querySelector('[data-act="qa-record"]'); if (b) b.click(); });
    await page.waitForTimeout(450);
    await probe('record', true);
    /* 表单底部保存按钮可见（横屏矮屏关键） */
    const saveVisible = await page.evaluate(() => {
      const b = document.querySelector('[data-act="form-save"]');
      if (!b) return 'no-save';
      const r = b.getBoundingClientRect();
      return r.bottom <= window.innerHeight + 1 && r.top >= 0 ? 'ok' : ('off ' + Math.round(r.top) + '..' + Math.round(r.bottom) + '/' + window.innerHeight);
    });
    ok(saveVisible === 'ok', name + ' 记工保存按钮在视口内: ' + saveVisible);
    await page.evaluate(() => window.handleBack && window.handleBack());
    await page.waitForTimeout(350);
    ok(errors.length === 0, name + ' 无页面错误 ' + errors.join(';'));
    await page.close();
    console.log('机型', name, '完成');
  }
  await browser.close();
  console.log('RESPONSIVE PASS', checks, 'checks');
})().catch(e => { console.error('RESPONSIVE FAIL', e.message); process.exit(1); });
