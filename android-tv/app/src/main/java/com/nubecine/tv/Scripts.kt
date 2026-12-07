package com.nubecine.tv

/** Código que se mete dentro de los reproductores de otros servicios (iframes) */
const val HIDE_BAR_JS = """
(function(){
  if (window.top === window) return;
  var CLS = '__nbhide', t = null, hidden = [];
  function addCss(){
    if (document.getElementById('__nbcss') || !document.head) return;
    var s = document.createElement('style'); s.id = '__nbcss';
    s.textContent = '.' + CLS + '{opacity:0!important;pointer-events:none!important;transition:opacity .4s!important}';
    document.head.appendChild(s);
  }
  function okBox(el, W, H){
    if (!el || el === document.body || el === document.documentElement) return false;
    if (el.tagName === 'VIDEO' || el.tagName === 'IFRAME' || el.tagName === 'CANVAS') return false;
    var r = el.getBoundingClientRect();
    if (r.width < 8 || r.height < 8) return false;
    if (r.top > H * 0.25 || r.height > H * 0.3) return false;
    if (el.querySelector('video,iframe,canvas')) return false;
    return true;
  }
  function targets(full){
    var W = innerWidth, H = innerHeight, out = [];
    if (!document.body || W < 200) return out;
    // Lo que hay arriba a la izquierda (y a lo largo de la franja superior): se sube hasta el bloque más grande que siga siendo "barra"
    var pts = [[0.03,0.06],[0.08,0.06],[0.15,0.06],[0.22,0.06],[0.3,0.06],[0.05,0.1],[0.12,0.1],[0.5,0.05],[0.9,0.06]];
    for (var i = 0; i < pts.length; i++) {
      var el = document.elementFromPoint(W * pts[i][0], H * pts[i][1]);
      if (!okBox(el, W, H)) continue;
      while (el.parentElement && okBox(el.parentElement, W, H)) el = el.parentElement;
      var dup = false;
      for (var j = 0; j < out.length; j++) if (out[j] === el || out[j].contains(el)) { dup = true; break; }
      if (!dup) out.push(el);
    }
    if (!full) return out;
    var all = document.body.getElementsByTagName('*');
    if (all.length > 4000) return out;
    for (var k = 0; k < all.length; k++) {
      var e = all[k], cs = getComputedStyle(e);
      if (cs.position !== 'absolute' && cs.position !== 'fixed') continue;
      if (!okBox(e, W, H)) continue;
      var r = e.getBoundingClientRect();
      if (r.left > W * 0.5) continue;
      var inside = false;
      for (var m = 0; m < out.length; m++) if (out[m].contains(e)) { inside = true; break; }
      if (!inside) out.push(e);
    }
    return out;
  }
  function show(){
    for (var i = 0; i < hidden.length; i++) hidden[i].classList.remove(CLS);
    hidden = [];
    clearTimeout(t);
    t = setTimeout(function(){ addCss(); hidden = targets(true); for (var i = 0; i < hidden.length; i++) hidden[i].classList.add(CLS); }, 4000);
  }
  ['keydown','mousemove','pointerdown','touchstart','focusin'].forEach(function(e){ addEventListener(e, show, true); });
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', show); else show();
  // Por si el reproductor vuelve a pintar la barra: se repasa cada 3 s mientras esté escondida
  setInterval(function(){ if (hidden.length && !document.hidden) { var n = targets(false); for (var i = 0; i < n.length; i++) if (hidden.indexOf(n[i]) < 0) { n[i].classList.add(CLS); hidden.push(n[i]); } } }, 3000);
})();
(function(){
  // Avisos de "¿Continuar viendo?" de los reproductores (Nuupload y similares): con el mando,
  // OK pulsa el botón marcado (por defecto Continuar) e Izquierda/Derecha cambian entre los dos.
  if (window.top === window) return;
  var sel = 0;
  function btns(){
    var out = [], all = document.getElementsByTagName('button');
    for (var i = 0; i < all.length; i++) {
      var b = all[i], t = (b.textContent || '').trim();
      if (t.length > 30 || !/continuar|reanudar|resume|desde el inicio|empezar de cero|desde el principio|start over/i.test(t)) continue;
      var r = b.getBoundingClientRect();
      if (r.width > 0 && r.height > 0) out.push(b);
    }
    out.sort(function(a, b){ return /continuar|reanudar|resume/i.test(a.textContent) ? -1 : /continuar|reanudar|resume/i.test(b.textContent) ? 1 : 0; });
    return out;
  }
  function mark(list){
    for (var i = 0; i < list.length; i++) list[i].style.outline = i === sel ? '3px solid #fff' : '';
    if (list[sel]) try { list[sel].focus({ preventScroll: true }); } catch (e) {}
  }
  function press(list){ var b = list[sel] || list[0]; sel = 0; if (b) b.click(); }
  addEventListener('keydown', function(e){
    var list = btns(); if (list.length < 2) return;
    if (e.key === 'ArrowLeft' || e.key === 'ArrowRight' || e.key === 'ArrowUp' || e.key === 'ArrowDown') { sel = sel ? 0 : 1; mark(list); e.preventDefault(); e.stopPropagation(); }
    else if (e.key === 'Enter' || e.key === ' ') { press(list); e.preventDefault(); e.stopPropagation(); }
  }, true);
  // El OK del mando llega como un toque en el centro de la pantalla: si no cae justo en un botón, se pulsa el marcado
  addEventListener('click', function(e){
    var list = btns(); if (list.length < 2) return;
    for (var i = 0; i < list.length; i++) if (list[i].contains(e.target)) return;
    e.preventDefault(); e.stopPropagation(); press(list);
  }, true);
  setInterval(function(){ if (document.hidden || innerWidth < 300) return; var list = btns(); if (list.length >= 2) mark(list); }, 2000);
})();
"""

/**
 * Mando a distancia dentro de los reproductores: Play/Pausa y avanzar/retroceder actúan directamente
 * sobre el vídeo, esté en el iframe que esté. Si ningún iframe tiene vídeo (p. ej. aún no ha empezado),
 * se avisa a la app para que "toque" el centro (el botón ▶ grande).
 */
const val CONTROL_JS = """
(function(){
  if (window.__nbCtl) return; window.__nbCtl = true;
  function fwd(m){ var f = document.getElementsByTagName('iframe'); for (var i = 0; i < f.length; i++) { try { f[i].contentWindow.postMessage(m, '*'); } catch (e) {} } }
  function video(){
    var vs = document.getElementsByTagName('video'), best = null;
    for (var i = 0; i < vs.length; i++) { var v = vs[i]; if (v.readyState > 0 || v.currentSrc) { if (!best || v.duration > best.duration) best = v; } }
    return best;
  }
  function act(m){
    var v = video();
    try { if (window.NubePlayer && NubePlayer.log) NubePlayer.log(location.host + ' ' + m + ' video=' + !!v + (v ? ' paused=' + v.paused + ' rs=' + v.readyState : '') + ' videos=' + document.getElementsByTagName('video').length + ' iframes=' + document.getElementsByTagName('iframe').length); } catch (e) {}
    if (!v) { fwd(m); return; }
    try {
      if (m === '__nb_toggle') { if (v.paused || v.ended) { var p = v.play(); if (p && p.catch) p.catch(function(){}); } else v.pause(); }
      else if (m === '__nb_play') { if (v.paused) { var q = v.play(); if (q && q.catch) q.catch(function(){}); } }
      else if (m.indexOf('__nb_seek:') === 0) { var s = +m.slice(10); if (isFinite(v.duration)) v.currentTime = Math.max(0, Math.min(v.duration - 1, v.currentTime + s)); }
      window.top.postMessage('__nb_done', '*');
    } catch (e) {}
  }
  window.addEventListener('message', function(e){
    var m = e.data;
    if (m === '__nb_done' && window.top === window) { window.__nbDone = true; return; }
    if (typeof m === 'string' && m.indexOf('__nb_') === 0 && m !== '__nb_done') act(m);
  });
  // JW Player (LuluStream, Nuupload…): audio en castellano y arranque automático
  if (window.top !== window) {
    var tries = 0, langSet = false;
    var tmr = setInterval(function(){
      if (++tries > 40) { clearInterval(tmr); return; }
      try {
        if (typeof window.jwplayer !== 'function') return;
        var p = window.jwplayer(); if (!p || typeof p.getAudioTracks !== 'function') return;
        var tr = p.getAudioTracks() || [];
        if (!langSet && tr.length > 1) {
          var idx = -1;
          for (var i = 0; i < tr.length; i++) {
            var n = ((tr[i].name || '') + ' ' + (tr[i].label || '') + ' ' + (tr[i].language || '')).toLowerCase();
            if (/latin|lat\b|mex/.test(n)) continue;
            if (/castellano|espa[ñn]ol|spanish|\bspa\b|\bes\b|\besp\b|cast/.test(n)) { idx = i; break; }
          }
          if (idx >= 0) { if (p.getCurrentAudioTrack() !== idx) p.setCurrentAudioTrack(idx); langSet = true; }
        }
        if (typeof p.getState === 'function' && p.getState() === 'idle' && window.__nbAuto !== false) p.play(true);
      } catch (e) {}
    }, 1500);
  }
  if (window.top === window) {
    window.__nbAct = function(m){
      window.__nbDone = false; act(m);
      if (m === '__nb_toggle' || m === '__nb_play') setTimeout(function(){ if (!window.__nbDone && window.NubePlayer) NubePlayer.tap(); }, 400);
    };
    window.__nbTry = function(m){ window.__nbDone = false; act(m);
    };
  }
})();
"""
