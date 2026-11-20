// TV Account Manager - Google 기기 활동 페이지(myaccount.google.com/device-activity) DOM 헬퍼.
//
// Google은 이 페이지의 공식 API를 제공하지 않고 CSS 클래스명은 난독화되어 수시로 바뀐다.
// 그래서 클래스명 대신 (1) 링크 URL 패턴 "device-activity/id/<id>" 와
// (2) 버튼/다이얼로그의 텍스트·aria-label·role 만 사용한다.
// 앱은 항상 hl=en 으로 페이지를 열지만, 한국어 UI 문구도 함께 인식한다.
//
// 이 스크립트는 상태를 읽고, 사용자가 수동으로 누를 버튼과 같은 버튼만 누른다.
// 비밀번호/2단계 인증 입력란에는 절대 접근하지 않는다.
(function () {
  if (window.__tam && window.__tam.version === 3) return;

  var norm = function (s) { return (s || '').replace(/\s+/g, ' ').trim(); };
  var SIGN_OUT_LABEL = /^(sign out|로그아웃)$/i;
  var SIGN_OUT_ARIA = /^(sign out|로그아웃)(\b|\s|$)/i;
  var SIGNED_OUT_TEXT = /(signed out|you.ve signed out|로그아웃됨|로그아웃했습니다|로그아웃되었습니다)/i;
  var SIGNED_OUT_HEADING = /(where you.ve signed out|signed out|로그아웃한)/i;
  var BLOCKED_TEXT = /(this browser or app may not be secure|couldn.t sign you in|브라우저 또는 앱이 안전하지 않|안전하지 않을 수 있습니다|로그인할 수 없음)/i;

  function visible(el) {
    if (!el || !el.getBoundingClientRect) return false;
    var r = el.getBoundingClientRect();
    if (r.width <= 0 || r.height <= 0) return false;
    var st = window.getComputedStyle(el);
    return st.visibility !== 'hidden' && st.display !== 'none' && st.opacity !== '0';
  }

  function textOf(el) { return norm(el.innerText || el.textContent || ''); }

  function mainRoot() {
    return document.querySelector('[role=main]') || document.querySelector('main') || document.body;
  }

  function dialogs() {
    return Array.prototype.slice
      .call(document.querySelectorAll('[role=dialog],[role=alertdialog],dialog[open]'))
      .filter(visible);
  }

  function inDialog(el) {
    return !!(el.closest && el.closest('[role=dialog],[role=alertdialog],dialog'));
  }

  function isSignOutControl(el) {
    var t = textOf(el);
    var aria = norm(el.getAttribute('aria-label'));
    if (SIGN_OUT_LABEL.test(t)) return true;
    // "Sign out of all sessions" 같은 확장 문구는 피하고, "Sign out" 단독/접두 aria-label 만 허용
    if (!t && SIGN_OUT_ARIA.test(aria)) return true;
    return false;
  }

  function controls(scope) {
    return Array.prototype.slice
      .call(scope.querySelectorAll('button,[role=button],a[role=link],a'))
      .filter(visible);
  }

  function signOutControls() {
    return controls(mainRoot()).filter(function (el) {
      return !inDialog(el) && isSignOutControl(el);
    });
  }

  function realClick(el) {
    el.scrollIntoView({ block: 'center' });
    var r = el.getBoundingClientRect();
    var opts = { bubbles: true, cancelable: true, view: window,
      clientX: r.left + r.width / 2, clientY: r.top + r.height / 2 };
    ['pointerdown', 'mousedown', 'pointerup', 'mouseup'].forEach(function (type) {
      var E = type.indexOf('pointer') === 0 && window.PointerEvent ? PointerEvent : MouseEvent;
      el.dispatchEvent(new E(type, opts));
    });
    el.click();
  }

  function signedOutHeadings() {
    return Array.prototype.slice
      .call(document.querySelectorAll('h1,h2,h3,h4,[role=heading]'))
      .filter(function (h) { return SIGNED_OUT_HEADING.test(textOf(h)); });
  }

  function after(a, b) { // b 가 문서 순서상 a 뒤에 있는가
    return !!(a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING);
  }

  function parseSessions(t) {
    var m = t.match(/(\d+)\s*sessions?/i) || t.match(/세션\s*(\d+)\s*개/) || t.match(/(\d+)\s*개\s*세션/);
    return m ? parseInt(m[1], 10) : 1;
  }

  window.__tam = {
    version: 3,

    pageState: function () {
      var body = document.body ? textOf(document.body) : '';
      return {
        url: location.href,
        host: location.hostname,
        ready: document.readyState === 'complete',
        onSignInPage: location.hostname === 'accounts.google.com',
        blocked: BLOCKED_TEXT.test(body),
        textLength: body.length
      };
    },

    // 현재 페이지가 해당 이메일 계정 컨텍스트인지 확인 (authuser 가 다른 계정으로 폴백되는 경우 방지)
    hasEmail: function (email) {
      return document.documentElement.innerHTML.toLowerCase().indexOf(String(email).toLowerCase()) >= 0;
    },

    // 기기 목록 페이지: 모든 device-activity/id/<id> 링크를 수집
    scan: function () {
      var heads = signedOutHeadings();
      var seen = {};
      var out = [];
      var links = document.querySelectorAll('a[href*="device-activity/id/"]');
      for (var i = 0; i < links.length; i++) {
        var a = links[i];
        var m = a.href.match(/device-activity\/id\/([^?#\/]+)/);
        if (!m || seen[m[1]]) continue;
        seen[m[1]] = true;
        var t = textOf(a) || norm(a.getAttribute('aria-label'));
        var underSignedOutHeading = heads.some(function (h) { return after(h, a); });
        out.push({
          id: m[1],
          text: t.slice(0, 300),
          sessions: parseSessions(t),
          signedOut: SIGNED_OUT_TEXT.test(t) || underSignedOutHeading
        });
      }
      return { url: location.href, count: out.length, devices: out };
    },

    // 기기 상세 페이지 상태
    detail: function () {
      var root = mainRoot();
      var t = textOf(root);
      return {
        url: location.href,
        onDetailPage: /device-activity\/id\//.test(location.href),
        signOutButtons: signOutControls().length,
        signedOutText: SIGNED_OUT_TEXT.test(t),
        dialogOpen: dialogs().length > 0,
        snippet: t.slice(0, 400)
      };
    },

    clickSignOut: function () {
      var c = signOutControls();
      if (!c.length) return false;
      realClick(c[0]);
      return true;
    },

    // 확인 다이얼로그의 "Sign out" 버튼 클릭
    confirmDialog: function () {
      var ds = dialogs();
      for (var i = 0; i < ds.length; i++) {
        var bs = controls(ds[i]).filter(isSignOutControl);
        if (bs.length) { realClick(bs[bs.length - 1]); return true; }
      }
      return false;
    }
  };
})();
