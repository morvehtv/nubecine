// Contenido "mediante reproductores": las películas y episodios no están en una nube,
// sino que cada uno tiene uno o varios enlaces de reproductor (iframe de otro servicio).
// Los títulos se añaden a mano desde Admin, con los datos de TMDB.
'use strict';
const crypto = require('crypto');

const SECTIONS = ['Películas', 'Series', 'Películas Animación', 'Películas Antiguas', 'Series Infantiles', 'Series Anime', 'Documentales', 'Docuseries', 'Telenovelas', 'Programas de TV', 'Sagas'];
const hash = (s) => crypto.createHash('sha1').update(s).digest('hex').slice(0, 16);
const fileIdOf = (tid, s, e) => 'p' + hash(s == null ? `${tid}:movie` : `${tid}:${s}:${e}`);

// Muchos servicios dan un enlace de "descarga/página" (/d/, /v/, /f/…) que no se puede poner en un
// iframe: se cambia por su enlace de reproductor (/e/ o /embed/).
const EMBED_RULES = [
  [/(^|\.)(byse[\w-]*|bysekoze)\./i, /^\/(?:d|f|v|download)\/([\w-]+)/, '/e/$1'],
  [/(^|\.)(byse[\w-]*|bysekoze)\./i, /^\/(?!e\/)([a-z0-9]{10,16})\/?$/i, '/e/$1'],
  [/(^|\.)(filemoon|moonplayer|kerapoxy|bf0skv|smdfs40r)\./i, /^\/(?:d|download)\/([\w-]+)/, '/e/$1'],
  [/(^|\.)(dood|doods|dsvplay|d000d|ds2play|myvidplay|vide0)\./i, /^\/(?:d|f)\/([\w-]+)/, '/e/$1'],
  // Streamtape y espejos: /v/ID/nombre.mp4 → /e/ID
  [/(^|\.)(streamtape|strtape|stape|streamta|tapecontent|tapeadsenjoyer|watchadsontape|tapeblocker|tapewithadblock|antiadtape|streamadblocker|shavetape)\./i, /^\/v\/([\w-]+)(?:\/.*)?$/, '/e/$1'],
  // LuluStream y espejos: /ID, /d/ID, /v/ID, /f/ID → /e/ID
  [/(^|\.)(lulustream|luluvdo|luluvdoo|lulu|lplaygo|luluvid|lulustream\d*)\./i, /^\/(?:d\/|v\/|f\/|download\/)?(?!e\/)([a-z0-9]{10,14})(?:\.html)?\/?$/i, '/e/$1'],
  // PowVideo y StreamPlay (tipo XFileSharing): /ID o /ID.html o /iframe-ID-WxH.html → /embed-ID.html
  [/(^|\.)(powvideo|povvideo|powv1deo|powvldeo|powvdeo)\./i, /^\/(?:iframe-)?(?!embed-)([a-z0-9]{12})(?:-\d+x\d+)?(?:\.html)?\/?$/i, '/embed-$1.html'],
  [/(^|\.)(streamplay|steamplay|streamp1ay|stre4mplay|streampiay)\./i, /^\/(?:iframe-)?(?!embed-)([a-z0-9]{12})(?:-\d+x\d+)?(?:\.html)?\/?$/i, '/embed-$1.html'],
  // StreamWish y sus dominios espejo (embedwish, hlswish, wishfast, playerwish, swdyu…): /f/ID, /d/ID, /v/ID o /ID → /e/ID
  [/(^|\.)([\w-]*wish[\w-]*|swdyu|swhoi|jwplayerhls|cdnwish)\./i, /^\/(?:f\/|d\/|v\/|download\/)?(?!e\/)([a-z0-9]{8,16})\/?$/i, '/e/$1'],
  [/(^|\.)(vidhide|vidhidepro|vidhidevip)\./i, /^\/(?:v|file|d)\/([\w-]+)/, '/embed/$1'],
  [/(^|\.)(voe|voe-unblock)\./i, /^\/(?!e\/)([\w-]{8,})$/, '/e/$1'],
];
// Servidores desactivados: sus enlaces no se guardan ni se reproducen
const DISABLED = /^$/; // ninguno: todos los servidores están activos
const isDisabled = (href) => { try { return DISABLED.test(new URL(href).hostname); } catch { return false; } };

function toEmbed(href) {
  let u; try { u = new URL(href); } catch { return href; }
  for (const [host, re, to] of EMBED_RULES) if (host.test(u.hostname) && re.test(u.pathname)) { u.pathname = u.pathname.replace(re, to); break; }
  // Cloudflare Stream (vídeos propios): cualquier enlace del vídeo → su reproductor (/UID/iframe), color verde y carga rápida
  if (/(^|\.)(cloudflarestream\.com|videodelivery\.net)$/i.test(u.hostname)) {
    const m = u.pathname.match(/^\/([0-9a-f]{32})(\/|$)/i);
    if (m) {
      const host = /videodelivery\.net$/i.test(u.hostname) ? 'iframe.videodelivery.net' : u.hostname;
      const out = new URL(`https://${host}/${m[1]}` + (/cloudflarestream\.com$/i.test(host) ? '/iframe' : ''));
      out.searchParams.set('preload', 'auto'); out.searchParams.set('primaryColor', '#52B54B'); out.searchParams.set('letterboxColor', 'transparent');
      return out.href;
    }
  }
  // Bunny Stream (vídeos propios): página /play/… o enlace /embed/… → su reproductor, carga rápida y arranque solo
  if (/(^|\.)(mediadelivery\.net)$/i.test(u.hostname)) {
    const m = u.pathname.match(/^\/(?:embed|play)\/(\d+)\/([0-9a-f-]{36})/i);
    if (m) {
      const out = new URL(`https://iframe.mediadelivery.net/embed/${m[1]}/${m[2]}`);
      out.searchParams.set('autoplay', 'true'); out.searchParams.set('preload', 'true'); out.searchParams.set('responsive', 'true');
      return out.href;
    }
  }
  // UnLimPlay: empezar siempre en castellano (su reproductor lo admite con ?ulp_lang=español)
  if (/(^|\.)unlimplay\./i.test(u.hostname)) u.searchParams.set('ulp_lang', 'español');
  // StreamTube (API oficial por id de TMDB): castellano, arranque automático, sin ficha y con nuestro color
  if (/(^|\.)streamtube\./i.test(u.hostname)) {
    if (!u.searchParams.has('lang')) u.searchParams.set('lang', 'ESP');
    u.searchParams.set('autoplay', '1'); u.searchParams.set('info', '0');
    if (!u.searchParams.has('skin')) u.searchParams.set('skin', 'minimal');
    if (!u.searchParams.has('color')) u.searchParams.set('color', '2f80ff');
  }
  return u.href;
}
// Enlaces de reproductor: solo http(s); si no se da nombre, el del servicio (p. ej. "voe.sx")
function cleanPlayers(list) {
  const out = [];
  for (const p of Array.isArray(list) ? list : []) {
    let url = String((p && p.url) || '').trim();
    const m = url.match(/<iframe[^>]*\ssrc=["']([^"']+)["']/i) || url.match(/<iframe[^>]*\ssrc=([^\s>"']+)/i); // también vale pegar el código <iframe> entero
    if (m) url = m[1];
    if (url.startsWith('//')) url = 'https:' + url;
    // Enlace pegado sin «https://» (p. ej. «bysekoze.com/d/xxxx» o «www.sitio.com/e/yyy»)
    else if (!/^[a-z][\w+.-]*:/i.test(url) && /^[\w-]+(\.[\w-]+)+(\/|$)/.test(url)) url = 'https://' + url;
    let u; try { u = new URL(url); } catch { continue; }
    if (!/^https?:$/.test(u.protocol)) continue;
    if (isDisabled(u.href)) continue;
    const name = String((p && p.name) || '').trim().slice(0, 40) || u.hostname.replace(/^www\./, '');
    out.push({ name, url: toEmbed(u.href) });
    if (out.length >= 10) break;
  }
  return out;
}

// Reproductor de StreamTube para un título con id de TMDB (película o capítulo)
function streamtubeFor(t, e) {
  if (!t || !t.tmdbId || t.saga) return null;
  const id = String(t.tmdbId).replace(/\D/g, ''); if (!id) return null;
  if (e) return e.season == null || e.episode == null ? null : `https://www.streamtube.nz/e/tv/${id}/${e.season}/${e.episode}`;
  return t.type === 'movie' ? `https://www.streamtube.nz/e/movie/${id}` : null;
}

function install(ctx) {
  const { route, D, db, send, fail, readBody, cfg, log, catalogChanged, sectionRank } = ctx;

  // Catálogo derivado de los títulos manuales: archivos virtuales y secciones
  function rebuild() {
    const files = {};
    for (const t of Object.values(D.titles)) {
      if (!t.manual) continue;
      if (t.type === 'movie') files[t.fileId] = { kind: 'player', root: '', path: '', titleId: t.id };
      else for (const s of Object.keys(t.seasons || {})) for (const e of t.seasons[s]) files[e.fileId] = { kind: 'player', root: '', path: '', titleId: t.id };
    }
    D.files = files;
    const count = {};
    for (const t of Object.values(D.titles)) count[t.section] = (count[t.section] || 0) + 1;
    D.sections = Object.keys(count).sort((a, b) => sectionRank(a) - sectionRank(b) || a.localeCompare(b, 'es'))
      .map((id) => ({ id, name: id, type: /serie|novela|program|docuserie/i.test(id) ? 'series' : 'movie', count: count[id] }));
    D.lastScan = { at: new Date().toISOString(), ms: 0, files: Object.keys(files).length, sections: D.sections.length, titles: Object.keys(D.titles).length, enriched: 0 };
  }

  // Se quita lo que venía de la nube (con copia de seguridad, una sola vez)
  function purgeCloud(dataFile) {
    if (D.settings.cloudPurged) return rebuild();
    const cloud = Object.values(D.titles).filter((t) => !t.manual);
    if (cloud.length) {
      try { require('fs').writeFileSync(dataFile.replace(/\.json$/, '') + `.copia-nube-${Date.now()}.json`, JSON.stringify(D)); } catch (e) { log('Copia de seguridad:', e.message); }
      for (const t of cloud) delete D.titles[t.id];
      D.media = {};
      log(`Modo reproductores: quitados ${cloud.length} títulos de la nube (hay copia de seguridad en data/)`);
    }
    D.settings.cloudPurged = true;
    rebuild(); db.save();
  }

  // ---- TMDB ----
  async function tmdb(pathname, params = {}) {
    if (!cfg.tmdbApiKey) throw new Error('Falta la clave de TMDB');
    const u = new URL('https://api.themoviedb.org/3' + pathname);
    u.searchParams.set('api_key', cfg.tmdbApiKey); u.searchParams.set('language', 'es-ES');
    for (const [k, v] of Object.entries(params)) u.searchParams.set(k, v);
    const r = await fetch(u, { signal: AbortSignal.timeout(15000) });
    if (!r.ok) throw new Error('TMDB respondió ' + r.status);
    return r.json();
  }
  const img = (p, w) => (p ? `https://image.tmdb.org/t/p/${w}${p}` : '');
  const today = () => new Date().toISOString().slice(0, 10);
  // Temporadas de una serie: «episodes» son los capítulos ya emitidos (los anunciados sin fecha o futuros no cuentan);
  // «total», los que tiene la temporada en TMDB. Sin «Especiales» (temporada 0).
  function tvSeasons(x) {
    const last = x.last_episode_to_air || null;
    return (x.seasons || []).filter((t) => t.season_number > 0).map((t) => {
      let aired = t.episode_count || 0;
      if (last) {
        if (t.season_number > last.season_number) aired = 0;
        else if (t.season_number === last.season_number) aired = Math.min(aired, last.episode_number);
      } else if (!t.air_date || t.air_date > today()) aired = 0;
      return { season: t.season_number, name: t.name || null, episodes: aired, total: t.episode_count || 0, year: parseInt((t.air_date || '').slice(0, 4), 10) || null };
    }).filter((t) => t.total > 0);
  }
  const epInfo = (e) => ({
    episode: e.episode_number, name: e.name || '', overview: e.overview || '', still: img(e.still_path, 'w300'),
    airDate: e.air_date || null, runtime: e.runtime || null, aired: !!e.air_date && e.air_date <= today(),
  });
  // Rellena los datos de cada capítulo (nombre, sinopsis, imagen, fecha y duración) desde TMDB
  async function fillEpisodes(t) {
    if (!t.tmdbId || t.type !== 'series' || t.saga) return;
    const id = String(t.tmdbId).replace(/\D/g, ''); if (!id) return;
    await Promise.all(Object.keys(t.seasons).map(async (sn) => {
      let list;
      try { list = (await tmdb(`/tv/${id}/season/${sn}`)).episodes || []; } catch { return; }
      const by = new Map(list.map((e) => [e.episode_number, epInfo(e)]));
      for (const ep of t.seasons[sn]) {
        const x = by.get(ep.episode); if (!x) { if (ep.still === undefined) ep.still = null; continue; }
        if (!ep.nameLocked && x.name && !/^(Episodio|Episode|Capítulo) \d+$/i.test(x.name)) ep.name = x.name.slice(0, 150);
        ep.overview = x.overview ? x.overview.slice(0, 1500) : ep.overview || null;
        ep.still = x.still || ep.still || null;
        ep.airDate = x.airDate || null; ep.runtime = x.runtime || null;
      }
    }));
  }
  route('GET', '/api/admin/tmdb/search', { admin: true }, async (req, res) => {
    const q = new URL(req.url, 'http://x').searchParams;
    const type = q.get('type') === 'tv' ? 'tv' : 'movie';
    try {
      const j = await tmdb(`/search/${type}`, { query: q.get('q') || '' });
      send(res, 200, (j.results || []).slice(0, 12).map((x) => ({
        tmdbId: x.id, type, title: x.title || x.name, year: parseInt((x.release_date || x.first_air_date || '').slice(0, 4), 10) || null,
        poster: img(x.poster_path, 'w185'), overview: x.overview || '',
      })));
    } catch (e) { fail(res, 502, e.message); }
  });
  route('GET', '/api/admin/tmdb/:type/:id', { admin: true }, async (req, res, p) => {
    const type = p.type === 'tv' ? 'tv' : 'movie';
    try {
      const x = await tmdb(`/${type}/${encodeURIComponent(p.id)}`);
      send(res, 200, {
        tmdbId: x.id, title: x.title || x.name, year: parseInt((x.release_date || x.first_air_date || '').slice(0, 4), 10) || null,
        overview: x.overview || '', posterUrl: img(x.poster_path, 'w500'), backdropUrl: img(x.backdrop_path, 'w1280'),
        genres: (x.genres || []).map((g) => g.name), rating: x.vote_average ? Math.round(x.vote_average * 10) / 10 : null,
        seasons: type === 'tv' ? tvSeasons(x) : undefined,
        status: x.status || undefined,
      });
    } catch (e) { fail(res, 502, e.message); }
  });
  route('GET', '/api/admin/tmdb/tv/:id/season/:n', { admin: true }, async (req, res, p) => {
    try {
      const x = await tmdb(`/tv/${encodeURIComponent(p.id)}/season/${encodeURIComponent(p.n)}`);
      send(res, 200, (x.episodes || []).map(epInfo));
    } catch (e) { fail(res, 502, e.message); }
  });

  // ---- Alta, edición y borrado ----
  route('GET', '/api/admin/manual/:id', { admin: true }, (req, res, p) => {
    const t = D.titles[p.id];
    if (!t || !t.manual) return fail(res, 404, 'No encontrado');
    send(res, 200, t);
  });
  route('POST', '/api/admin/manual', { admin: true }, async (req, res) => {
    const b = await readBody(req, 4e6);
    const type = b.type === 'series' ? 'series' : 'movie';
    const title = String(b.title || '').trim().slice(0, 150);
    if (!title) return fail(res, 400, 'Falta el título.');
    const section = String(b.section || '').trim().slice(0, 40) || (type === 'movie' ? 'Películas' : 'Series');
    const old = b.id && D.titles[b.id] && D.titles[b.id].manual ? D.titles[b.id] : null;
    const id = old ? old.id : 'm' + crypto.randomBytes(5).toString('hex');
    const t = {
      id, manual: true, type, section, title, year: parseInt(b.year, 10) || null, addedAt: old ? old.addedAt : new Date().toISOString(),
      saga: section.toLowerCase() === 'sagas' || undefined,
      tmdbId: b.tmdbId || null,
      meta: {
        tmdbChecked: true, overview: String(b.overview || '').slice(0, 3000) || null,
        posterUrl: /^https:\/\//.test(b.posterUrl || '') ? b.posterUrl : null, backdropUrl: /^https:\/\//.test(b.backdropUrl || '') ? b.backdropUrl : null,
        genres: (Array.isArray(b.genres) ? b.genres : String(b.genres || '').split(',')).map((g) => String(g).trim()).filter(Boolean).slice(0, 8),
        rating: Number(b.rating) || null,
      },
      edited: old ? old.edited : undefined,
    };
    if (type === 'movie') {
      t.fileId = fileIdOf(id); t.players = cleanPlayers(b.players); t.subs = [];
      if (!t.players.length) return fail(res, 400, 'Añade al menos un enlace de reproductor.');
    } else {
      t.seasons = {};
      for (const e of Array.isArray(b.episodes) ? b.episodes : []) {
        const s = parseInt(e.season, 10), n = parseInt(e.episode, 10);
        const players = cleanPlayers(e.players);
        if (!(s >= 0) || !(n >= 1) || !players.length) continue;
        const prev = old && old.seasons && (old.seasons[s] || []).find((x) => x.episode === n);
        const name = String(e.name || '').trim().slice(0, 150) || null;
        (t.seasons[s] = t.seasons[s] || []).push({
          season: s, episode: n, name, fileId: fileIdOf(id, s, n), subs: [], players,
          // Si el nombre se escribió a mano (distinto al de TMDB que tenía), se respeta
          nameLocked: !!(e.nameLocked || (prev && prev.nameLocked)) || undefined,
          overview: prev ? prev.overview : null, still: prev ? prev.still : null, airDate: prev ? prev.airDate : null, runtime: prev ? prev.runtime : null,
        });
      }
      for (const s of Object.keys(t.seasons)) t.seasons[s].sort((a, b2) => a.episode - b2.episode);
      if (!Object.keys(t.seasons).length) return fail(res, 400, 'Añade al menos un episodio con su enlace de reproductor.');
      await fillEpisodes(t);
    }
    D.titles[id] = t;
    rebuild(); db.save();
    catalogChanged(old ? [] : [id]);
    send(res, 200, { ok: true, id });
  });
  // Borrar TODOS los enlaces de reproductores (películas y episodios). Se guarda una copia por si acaso.
  route('POST', '/api/admin/clear-players', { admin: true }, (req, res) => {
    const backup = {}; let n = 0;
    for (const t of Object.values(D.titles)) {
      if (!t.manual) continue;
      if (t.type === 'movie') { if ((t.players || []).length) { backup[t.id] = { players: t.players }; n += t.players.length; t.players = []; } }
      else for (const s of Object.keys(t.seasons || {})) for (const e of t.seasons[s]) {
        if ((e.players || []).length) { (backup[t.id] = backup[t.id] || { eps: {} }).eps = backup[t.id].eps || {}; backup[t.id].eps[e.fileId] = e.players; n += e.players.length; e.players = []; }
      }
    }
    D.playersBackup = { at: new Date().toISOString(), data: backup };
    db.save(); catalogChanged([]);
    log('Enlaces de reproductores borrados:', n);
    send(res, 200, { ok: true, removed: n });
  });
  // Deshacer el borrado anterior
  route('POST', '/api/admin/restore-players', { admin: true }, (req, res) => {
    const b = D.playersBackup && D.playersBackup.data; if (!b) return fail(res, 404, 'No hay copia');
    let n = 0;
    for (const [id, v] of Object.entries(b)) {
      const t = D.titles[id]; if (!t) continue;
      if (v.players) { t.players = v.players; n += v.players.length; }
      if (v.eps) for (const s of Object.keys(t.seasons || {})) for (const e of t.seasons[s]) if (v.eps[e.fileId]) { e.players = v.eps[e.fileId]; n += e.players.length; }
    }
    db.save(); catalogChanged([]);
    send(res, 200, { ok: true, restored: n });
  });
  route('DELETE', '/api/admin/manual/:id', { admin: true }, (req, res, p) => {
    const t = D.titles[p.id];
    if (!t) return fail(res, 404, 'No encontrado');
    delete D.titles[p.id];
    for (const list of Object.values(D.mylist || {})) { const i = list.indexOf(p.id); if (i >= 0) list.splice(i, 1); }
    rebuild(); db.save(); catalogChanged([]);
    send(res, 200, { ok: true });
  });

  // Series que ya estaban guardadas sin los datos de sus capítulos: se completan solas al arrancar
  setTimeout(async () => {
    if (!cfg.tmdbApiKey) return;
    let n = 0;
    for (const t of Object.values(D.titles)) {
      if (!t.manual || t.type !== 'series' || !t.tmdbId || t.saga) continue;
      if (Object.values(t.seasons || {}).flat().every((e) => e.still !== undefined)) continue;
      try { await fillEpisodes(t); n++; } catch {}
    }
    if (n) { rebuild(); db.save(); catalogChanged([]); log('Datos de capítulos completados desde TMDB en', n, 'series'); }
  }, 20000);

  return { rebuild, purgeCloud, sections: SECTIONS };
}

module.exports = { isDisabled, streamtubeFor, install, cleanPlayers, toEmbed, SECTIONS };
