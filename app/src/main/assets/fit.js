// 手机上看电脑里的 HTML 汇报：页面多半是照电脑宽度写的，打开时按这台手机的宽度重新排一遍。
// 只改放不下的地方；页面自己适配好了的不动
(function () {
  function fit() {
    var W = document.documentElement.clientWidth;
    if (!W || W > 760 || !document.body) return;
    var all = function (s) { return Array.prototype.slice.call(document.querySelectorAll(s)); };
    var set = function (e, k, v) { e.style.setProperty(k, v, 'important'); };
    var words = function (e) { return (e.textContent || '').trim().length; };
    var skip = function (e) { return e.closest('svg,table,pre,.ade-x'); };
    // 放进能左右滑的框里
    var slide = function (e) {
      if (e.parentElement.classList.contains('ade-x')) return;
      var b = document.createElement('div');
      b.className = 'ade-x';
      b.setAttribute('style', 'overflow-x:auto;max-width:100%;min-width:0;-webkit-overflow-scrolling:touch');
      e.parentNode.insertBefore(b, e); b.appendChild(e);
    };
    set(document.body, 'min-width', '0');
    var els = all('body, body *').filter(function (e) { return !skip(e); });
    // 两边留白：电脑上的大留白收窄
    els.forEach(function (e) {
      var c = getComputedStyle(e), r = e.getBoundingClientRect();
      if (r.width < W * 0.7) return;
      ['left', 'right'].forEach(function (s) {
        if (parseFloat(c['padding-' + s] || c.getPropertyValue('padding-' + s)) > 20) set(e, 'padding-' + s, '14px');
        if (parseFloat(c.getPropertyValue('margin-' + s)) > 40) set(e, 'margin-' + s, '0');
      });
    });
    // 多栏：字多的格子被挤得太窄、或者整排放不下，就少放几栏
    for (var pass = 0; pass < 2; pass++) els.forEach(function (e) {
      var c = getComputedStyle(e), kids = Array.prototype.filter.call(e.children, function (k) { return k.getBoundingClientRect().width > 0 && !/absolute|fixed/.test(getComputedStyle(k).position); });
      if (kids.length < 2) return;
      var over = e.scrollWidth > e.clientWidth + 1 || e.getBoundingClientRect().right > W + 1;
      var tight = kids.some(function (k) { var w = k.getBoundingClientRect().width; return (words(k) > 40 && w < 150) || (words(k) > 12 && w < 64); });
      if (!over && !tight) return;
      if (/grid/.test(c.display)) {
        var cols = c.gridTemplateColumns.split(' ').length;
        if (cols < 2 && !over) return;
        // 数字卡片这类短的留两栏，字多的一栏
        var short = kids.every(function (k) { return words(k) <= 40; });
        set(e, 'grid-template-columns', short && cols > 2 && pass === 0 ? 'repeat(2,minmax(0,1fr))' : 'minmax(0,1fr)');
        set(e, 'grid-template-areas', 'none');
        kids.forEach(function (k) { set(k, 'grid-column', 'auto'); set(k, 'grid-row', 'auto'); set(k, 'min-width', '0'); });
      } else if (/flex/.test(c.display) && /^row/.test(c.flexDirection)) {
        if (pass === 0 && c.flexWrap === 'nowrap' && !tight) set(e, 'flex-wrap', 'wrap');
        else if (tight) { set(e, 'flex-direction', 'column'); set(e, 'align-items', 'stretch'); kids.forEach(function (k) { set(k, 'width', 'auto'); set(k, 'flex', '0 0 auto'); }); }
        kids.forEach(function (k) { set(k, 'max-width', '100%'); set(k, 'min-width', '0'); });
      } else if (parseInt(c.columnCount, 10) > 1) set(e, 'column-count', '1');
    });
    // 图：缩小了还看得清的缩到屏宽；字多的大图缩了看不清，留大一点左右滑着看
    all('svg').forEach(function (e) {
      if (e.parentElement.closest('svg')) return;
      var vb = e.viewBox && e.viewBox.baseVal, w = vb && vb.width || e.getBoundingClientRect().width, box = e.parentElement.clientWidth || W;
      if (w <= box * 1.2 && e.getBoundingClientRect().width <= box + 1) return;
      if (!(vb && vb.width)) { if (e.getBoundingClientRect().width > box + 1) slide(e); return; }
      var size = 99;
      Array.prototype.forEach.call(e.querySelectorAll('text'), function (t) { size = Math.min(size, parseFloat(getComputedStyle(t).fontSize) || 99); });
      var need = size === 99 ? box : Math.min(w, Math.max(box, w * Math.min(1, 9 / size)));
      set(e, 'height', 'auto'); set(e, 'min-width', '0');
      if (need > box * 1.15) { set(e, 'max-width', 'none'); set(e, 'width', Math.round(need) + 'px'); slide(e); }
      else { set(e, 'max-width', '100%'); }
    });
    all('img,video,canvas,iframe').forEach(function (e) { set(e, 'max-width', '100%'); if (e.tagName !== 'IFRAME') set(e, 'height', 'auto'); });
    // 表格、代码：自己左右滑，不撑破整页
    all('table').forEach(function (e) {
      if (e.parentElement.closest('table')) return;
      // 有一列被挤成一两个字一行：表格放宽，左右滑着看
      var row = 0, tight = Array.prototype.some.call(e.querySelectorAll('td,th'), function (d) { row = Math.max(row, d.parentElement.children.length); return words(d) > 30 && d.getBoundingClientRect().width < 100; });
      if (tight) set(e, 'min-width', Math.min(900, row * 150) + 'px');
      if (e.getBoundingClientRect().width > (e.parentElement.clientWidth || W) + 1) slide(e);
    });
    all('pre').forEach(function (e) { set(e, 'max-width', '100%'); set(e, 'overflow-x', 'auto'); });
    // 还有写死宽度、不换行的
    els.forEach(function (e) {
      if (skip(e) || e.getBoundingClientRect().right <= W + 1) return;
      var c = getComputedStyle(e);
      if (/absolute|fixed/.test(c.position)) return;
      for (var p = e.parentElement; p && p !== document.body; p = p.parentElement) if (/auto|scroll|hidden/.test(getComputedStyle(p).overflowX)) return;
      set(e, 'min-width', '0'); set(e, 'max-width', '100%'); set(e, 'box-sizing', 'border-box');
      if (e.getBoundingClientRect().width > W) set(e, 'width', 'auto');
      if (/nowrap/.test(c.whiteSpace)) set(e, 'white-space', 'normal');
      set(e, 'overflow-wrap', 'anywhere');
    });
  }
  var go = function () { try { fit(); } catch (e) { } };
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', go); else go();
  var w = window.innerWidth;
  window.addEventListener('resize', function () { if (window.innerWidth !== w) { w = window.innerWidth; go(); } });
})();
