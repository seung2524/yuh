// automation.js 의 DOM 판별 로직을 Google 기기 활동 페이지 구조를 흉내낸 목업 HTML 로 검증한다.
// 실행: node tools/js-test/automation.test.js  (사전 설치된 Playwright Chromium 사용)
const { chromium } = require('playwright');
const fs = require('fs');
const path = require('path');
const assert = require('assert');

const script = fs.readFileSync(path.join(__dirname, '../../app/src/main/assets/automation.js'), 'utf8');

const LIST = `<html><body>
<header><div role="button" aria-label="Google Account: Kim (tester@gmail.com)"></div>
  <a href="#" style="display:block">Sign out</a></header>
<div role="main">
  <h2>Android TV</h2>
  <a href="./device-activity/id/AAA111?authuser=0">MA4000 Android TV · 2 sessions · Seoul, South Korea</a>
  <a href="./device-activity/id/BBB222?authuser=0">KSTB6188 · Seoul · 3 hours ago</a>
  <a href="./device-activity/id/BBB222?authuser=0">duplicate link same id</a>
  <h2>Android phone</h2>
  <a href="./device-activity/id/CCC333?authuser=0">Galaxy S24 · This device</a>
  <h2>Where you've signed out</h2>
  <a href="./device-activity/id/DDD444?authuser=0">MA4000 · Signed out</a>
  <a href="./device-activity/id/EEE555?authuser=0">KSTB6188 · Nov 1</a>
</div></body></html>`;

const DETAIL = `<html><body>
<div role="main">
  <h1>MA4000</h1>
  <div id="sessions">
    <div class="s">Session 1 <button id="b1">Sign out</button></div>
    <div class="s">Session 2 <div role="button" id="b2">Sign out</div></div>
  </div>
  <button style="display:none">Sign out</button>
  <button>Sign out of all other sessions</button>
</div>
<script>
  document.querySelectorAll('#sessions .s').forEach(function(s){
    s.querySelector('[id^=b]').addEventListener('click', function(){
      var d = document.createElement('div'); d.setAttribute('role','dialog');
      d.innerHTML = 'Sign out of MA4000? <button>Cancel</button> <button class="ok">Sign out</button>';
      d.querySelector('.ok').addEventListener('click', function(){ s.remove(); d.remove();
        if(!document.querySelector('#sessions .s')) document.querySelector('[role=main]').insertAdjacentHTML('beforeend','<p>You signed out of this device</p>'); });
      document.body.appendChild(d);
    });
  });
</script></body></html>`;

(async () => {
  const browser = await chromium.launch();
  const page = await browser.newPage();
  const ev = (expr) => page.evaluate(script + '\n;JSON.stringify(' + expr + ')').then(JSON.parse);

  await page.route('**/*', (r) => {
    const u = r.request().url();
    r.fulfill({ contentType: 'text/html; charset=utf-8', body: u.includes('/id/') ? DETAIL : LIST });
  });

  // 목록
  await page.goto('https://myaccount.google.com/device-activity?hl=en');
  const scan = await ev('__tam.scan()');
  assert.strictEqual(scan.count, 5, 'id 중복 제거 후 5개');
  const byId = Object.fromEntries(scan.devices.map((d) => [d.id, d]));
  assert.strictEqual(byId.AAA111.sessions, 2);
  assert.strictEqual(byId.AAA111.signedOut, false);
  assert.strictEqual(byId.BBB222.signedOut, false);
  assert.strictEqual(byId.DDD444.signedOut, true, '텍스트 Signed out');
  assert.strictEqual(byId.EEE555.signedOut, true, '로그아웃 섹션 아래');
  assert.strictEqual(await ev('__tam.hasEmail("Tester@gmail.com")'), true);
  assert.strictEqual(await ev('__tam.hasEmail("other@gmail.com")'), false);
  assert.strictEqual((await ev('__tam.detail()')).signOutButtons, 0, '헤더의 Sign out 은 main 밖이므로 제외');
  const ps = await ev('__tam.pageState()');
  assert.strictEqual(ps.onSignInPage, false);

  // 상세 + 로그아웃 흐름
  await page.goto('https://myaccount.google.com/device-activity/id/AAA111?hl=en');
  let det = await ev('__tam.detail()');
  assert.strictEqual(det.signOutButtons, 2, '숨김 버튼/"Sign out of all" 제외, 세션 2개');
  assert.strictEqual(await ev('__tam.confirmDialog()'), false, '다이얼로그 없을 때 false');
  for (let i = 0; i < 2; i++) {
    assert.strictEqual(await ev('__tam.clickSignOut()'), true);
    assert.strictEqual((await ev('__tam.detail()')).dialogOpen, true);
    assert.strictEqual(await ev('__tam.confirmDialog()'), true);
  }
  det = await ev('__tam.detail()');
  assert.strictEqual(det.signOutButtons, 0);
  assert.strictEqual(det.signedOutText, true);
  assert.strictEqual(await ev('__tam.clickSignOut()'), false);

  // 로그인/차단 페이지 감지
  await page.unroute('**/*');
  await page.route('**/*', (r) => r.fulfill({ contentType: 'text/html; charset=utf-8',
    body: '<html><body><h1>Couldn’t sign you in</h1><p>This browser or app may not be secure.</p></body></html>' }));
  await page.goto('https://accounts.google.com/v3/signin/rejected');
  const bl = await ev('__tam.pageState()');
  assert.strictEqual(bl.onSignInPage, true);
  assert.strictEqual(bl.blocked, true);

  // 한국어 UI
  await page.unroute('**/*');
  await page.route('**/*', (r) => r.fulfill({ contentType: 'text/html; charset=utf-8',
    body: '<html><body><main><a href="/device-activity/id/KKK">KSTB6188 · 세션 3개</a><h2>로그아웃한 기기</h2><a href="/device-activity/id/LLL">MA4000</a><button>로그아웃</button></main></body></html>' }));
  await page.goto('https://myaccount.google.com/device-activity');
  const ko = await ev('__tam.scan()');
  assert.strictEqual(ko.devices[0].sessions, 3);
  assert.strictEqual(ko.devices[0].signedOut, false);
  assert.strictEqual(ko.devices[1].signedOut, true);
  assert.strictEqual((await ev('__tam.detail()')).signOutButtons, 1);

  await browser.close();
  console.log('automation.js: all assertions passed');
})().catch((e) => { console.error(e); process.exit(1); });
