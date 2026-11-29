/* 影视仓 0.2 · 交互原型
   数据只读自 8903 预览 API；播放为模拟交互，不是实际视频。 */
(() => {
  'use strict';

  window.__errors = [];
  window.addEventListener('error', (e) => window.__errors.push(String(e.message || e)));
  window.addEventListener('unhandledrejection', (e) => window.__errors.push(String(e.reason || e)));

  const $ = (sel, root = document) => root.querySelector(sel);
  const $$ = (sel, root = document) => [...root.querySelectorAll(sel)];
  const esc = (value) => String(value ?? '').replace(/[&<>"']/g, (c) => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
  }[c]));
  // innerHTML 只用于拼接已经过 esc() 的本地原型数据；没有远端用户输入。

  const state = {
    screen: 'home',
    previous: 'home',
    detail: null,
    current: null,
    episode: '',
    playing: true,
    progress: 0.18,
    selectedLine: '',
    favorites: new Set(),
    history: [],
    query: ''
  };

  let DATA = null;
  let allItems = [];
  let hero = null;
  let toastTimer = null;
  let ticker = null;

  try {
    const saved = JSON.parse(localStorage.getItem('yingyin-v02') || '{}');
    state.favorites = new Set(Array.isArray(saved.favorites) ? saved.favorites : []);
    state.history = Array.isArray(saved.history) ? saved.history : [];
  } catch (_) { /* 原型在隐私模式下也能跑 */ }

  const persist = () => {
    try {
      localStorage.setItem('yingyin-v02', JSON.stringify({
        favorites: [...state.favorites],
        history: state.history.slice(-30)
      }));
    } catch (_) {}
  };

  const imageUrl = (item) => item && item.picB64 ? `/img?u=${encodeURIComponent(item.picB64)}` : (item?.pic || '');
  const unique = (arr) => [...new Set(arr.filter(Boolean))];
  const prettyType = (value) => String(value || '').split(',').map((s) => s.trim()).filter(Boolean).join(' / ');
  const metaText = (item) => [item.year, item.area, prettyType(item.type)].filter(Boolean).join(' · ');
  const sourceNames = (item) => unique((item.sources || []).map((s) => s.name));

  const playSvg = '<svg viewBox="0 0 24 24"><path d="M8 5.5v13l10-6.5-10-6.5Z"/></svg>';
  const pauseSvg = '<svg viewBox="0 0 24 24"><path d="M7 5h3.2v14H7zM13.8 5H17v14h-3.2z"/></svg>';

  function toast(text) {
    const el = $('#toast');
    if (!el) return;
    el.textContent = text;
    el.classList.add('show');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => el.classList.remove('show'), 2200);
  }

  function imageTag(item, extra = '') {
    if (!item) return '';
    return `<img ${extra} src="${esc(imageUrl(item))}" alt="" loading="lazy" decoding="async" onerror="this.closest('.poster,.result-art,.continue-art,.detail-backdrop')?.classList.add('broken')">`;
  }

  function posterCard(item) {
    return `<button class="poster-card" data-title="${esc(item.title)}" aria-label="${esc(item.title)}">
      <div class="poster">
        ${imageTag(item)}
        ${item.sourceCount ? `<span class="source-badge ${item.sourceCount >= 4 ? 'gold' : ''}">${item.sourceCount} 源</span>` : ''}
      </div>
      <div class="poster-title">${esc(item.title)}</div>
      <div class="poster-meta">${esc([item.year, item.area].filter(Boolean).join(' · ') || item.type || '')}</div>
    </button>`;
  }

  function sectionRow(section) {
    return `<div class="section-head">
      <h2>${esc(section.name)}</h2>
      <button class="section-more" data-cat="${esc(section.cat)}">全部 ${section.items.length} <span>›</span></button>
    </div>
    <div class="poster-row">${section.items.slice(0, 8).map(posterCard).join('')}</div>`;
  }

  function renderHome() {
    const heroTitle = $('#heroTitle');
    hero = DATA.hero && DATA.hero.sourceCount >= 4
      ? DATA.hero
      : [...allItems].sort((a, b) => b.sourceCount - a.sourceCount)[0];

    if (hero) {
      $('#heroBg').style.backgroundImage = `url("${imageUrl(hero)}")`;
      $('#heroPoster').innerHTML = imageTag(hero);
      $('#heroCard').dataset.title = hero.title;
      heroTitle.textContent = hero.title;
      $('#heroMeta').textContent = [hero.area, prettyType(hero.type), `${hero.sourceCount} 个源`].filter(Boolean).join(' · ');
    } else {
      heroTitle.textContent = '暂无片源';
    }

    const cont = DATA.continue || allItems[0];
    $('#continueCard').innerHTML = cont ? `<article class="continue-card" data-title="${esc(cont.title)}">
      <div class="continue-art">${imageTag(cont)}</div>
      <div class="continue-info">
        <div class="continue-kicker">CONTINUE WATCHING · ${esc(cont.cat === 'movie' ? '正片' : (cont.episode || '第 8 集'))}</div>
        <b>${esc(cont.title)}</b>
        <p>上次看到 ${esc(cont.position || '00:48:12')} · 还剩 1 小时 29 分</p>
        <div class="mini-progress"><i style="width:${Math.round((cont.progress || 0.62) * 100)}%"></i></div>
      </div>
      <button class="continue-play" data-play-title="${esc(cont.title)}" aria-label="继续播放">▶</button>
    </article>` : '';

    $('#continueMeta').textContent = cont ? `${Math.round((cont.progress || 0.62) * 100)}% · 接着看` : '还没有记录';
    $('#homeSections').innerHTML = DATA.sections.map(sectionRow).join('');
  }

  function openDetail(title) {
    const item = allItems.find((x) => x.title === title);
    if (!item) return;
    state.previous = state.screen === 'detail' ? 'home' : state.screen;
    state.detail = item;
    state.selectedLine = sourceNames(item)[0] || '自动选优';
    if (!state.history.includes(title)) state.history.push(title);
    persist();
    renderDetail(item);
    showScreen('detail', { tab: false });
  }

  function renderDetail(item) {
    $('#detailBackdrop').style.backgroundImage = `url("${imageUrl(item)}")`;
    $('#detailKicker').textContent = `${item.cat === 'movie' ? 'FILM' : item.cat === 'series' ? 'SERIES' : item.cat === 'anime' ? 'ANIME' : 'SHOW'} / ${item.year || '—'} / ${item.area || '—'}`;
    $('#detailTitle').textContent = item.title;
    $('#detailMeta').textContent = [metaText(item), item.remarks].filter(Boolean).join('  ·  ') || '信息待补';
    $('#detailSources').textContent = `本片 ${item.sourceCount} 个源`;
    $('#detailDesc').textContent = `片源简介暂缺。这里保留正式版的信息层级：年份、地区、类型、简介、线路与选集。当前页面使用 ${item.sourceCount} 个真实聚合条目，海报来自预览 API。`;

    const names = sourceNames(item);
    const chips = $('#detailSourceChips');
    chips.innerHTML = names.length ? names.map((n, i) => `<button class="source-chip ${n === state.selectedLine ? 'on' : ''}" data-source="${esc(n)}">${esc(n)}<em>${i === 0 ? '自动' : '备用'}</em></button>`).join('') : '<span class="pill">暂无可用线路</span>';

    const movie = item.cat === 'movie' || (item.remarks || '').includes('正片') || (item.remarks || '').includes('HD');
    const episodeLabels = movie ? ['正片'] : Array.from({ length: 8 }, (_, i) => `第 ${i + 1} 集`);
    $('#detailEpisodesHint').textContent = movie ? '单片' : '演示选集';
    $('#detailEpisodes').innerHTML = episodeLabels.map((ep, i) => `<button class="episode ${i === 0 ? 'on' : ''}" data-episode="${esc(ep)}">${esc(ep)}${movie ? '<small>2:18:00</small>' : `<small>${i === 0 ? '最新' : '演示'}</small>`}</button>`).join('');

    updateFavUI(item.title);
  }

  function updateFavUI(title) {
    const on = state.favorites.has(title);
    const heart = $('#detailFav');
    const text = $('#detailFavText');
    if (heart) heart.classList.toggle('fav-on', on);
    if (text) {
      text.textContent = on ? '已收藏' : '收藏';
      text.classList.toggle('btn-ghost-on', on);
    }
  }

  function toggleFavorite(title) {
    if (state.favorites.has(title)) state.favorites.delete(title);
    else state.favorites.add(title);
    persist();
    updateFavUI(title);
    renderMe();
    toast(state.favorites.has(title) ? '已加入收藏' : '已取消收藏');
  }

  function openSearch() {
    showScreen('search');
    setTimeout(() => $('#searchInput')?.focus(), 120);
  }

  function renderSearch() {
    const q = state.query.trim().toLowerCase();
    const results = q
      ? allItems.filter((x) => [x.title, x.type, x.area, x.remarks].join(' ').toLowerCase().includes(q))
      : allItems.slice(0, 10);
    $('#searchHead').textContent = q ? '搜索结果' : '最近入库';
    $('#searchCount').textContent = q ? `${results.length} 部` : '来自 22 条源';
    $('#searchClear').classList.toggle('show', Boolean(q));

    $('#searchResults').innerHTML = results.length ? results.map((item) => `<button class="result" data-title="${esc(item.title)}">
      <div class="result-art">${imageTag(item)}</div>
      <div class="result-info">
        <b>${esc(item.title)}</b>
        <p>${esc([metaText(item), item.remarks].filter(Boolean).join(' · '))}</p>
        <div class="result-meta">
          <span class="pill accent">${item.sourceCount} 个源</span>
          <span class="pill">${esc(item.area || '—')}</span>
          <span class="pill">${esc(item.year || '—')}</span>
        </div>
      </div>
      <span class="result-arrow">›</span>
    </button>`).join('') : `<div class="empty-state"><b>没有找到</b>换一个片名、地区或类型试试。</div>`;
  }

  function openCategory(cat) {
    const section = DATA.sections.find((s) => s.cat === cat);
    if (!section) return;
    state.previous = 'home';
    $('#categoryTitle').textContent = section.name;
    $('#categorySub').textContent = '全部片单';
    $('#categoryCount').textContent = `${section.items.length} 部`;
    $('#categoryGrid').innerHTML = section.items.map(posterCard).join('');
    showScreen('category', { tab: false });
  }

  function renderMe() {
    if (!DATA) return;
    $('#statFav').textContent = state.favorites.size;
    $('#statHistory').textContent = state.history.length;
    $('#statSource').textContent = DATA.appSources || 12;
    $('#meOnline').textContent = '6';
  }

  function startTicker() {
    clearInterval(ticker);
    ticker = setInterval(() => {
      if (state.screen !== 'player' || !state.playing) return;
      state.progress = Math.min(0.999, state.progress + 0.00055);
      updateProgress();
      if (state.progress >= 0.999) {
        state.playing = false;
        updatePlayUI();
      }
    }, 1000);
  }

  function durationSeconds() {
    return state.current?.cat === 'movie' ? 8280 : 2700;
  }

  function formatTime(seconds) {
    const s = Math.max(0, Math.floor(seconds));
    const h = Math.floor(s / 3600);
    const m = Math.floor((s % 3600) / 60);
    const sec = s % 60;
    return h ? `${h}:${String(m).padStart(2, '0')}:${String(sec).padStart(2, '0')}` : `${m}:${String(sec).padStart(2, '0')}`;
  }

  function updateProgress() {
    const total = durationSeconds();
    $('#playerProgress').style.width = `${Math.max(2, state.progress * 100)}%`;
    $('#playerTime').textContent = formatTime(total * state.progress);
    $('#playerDuration').textContent = formatTime(total);
  }

  function updatePlayUI() {
    const play = $('#playerPlay');
    if (!play) return;
    play.classList.toggle('paused', !state.playing);
    play.innerHTML = state.playing ? pauseSvg : playSvg;
    $('#playerToggle').textContent = state.playing ? '暂停' : '播放';
  }

  function openPlayer(item, episode = '') {
    if (!item) return;
    state.current = item;
    state.episode = episode;
    state.playing = true;
    state.progress = 0.18;
    state.selectedLine = (item === state.detail && sourceNames(item).includes(state.selectedLine))
      ? state.selectedLine
      : (sourceNames(item)[0] || '自动选优');
    $('#playerBg').style.backgroundImage = `url("${imageUrl(item)}")`;
    $('#playerTitle').textContent = item.title;
    $('#playerSub').textContent = `${episode || (item.cat === 'movie' ? '正片' : '第 1 集')} · 交互播放演示`;
    $('#qualityWarn').textContent = item.title === '索命债' ? '这个源实测约 0.18 Mbps，建议换源' : '';
    $('#qualityChip').textContent = item.title === '索命债' ? '1080P · 0.18 Mbps' : '自动选优 · 1080P';
    updatePlayUI();
    updateProgress();
    showScreen('player', { tab: false });
    startTicker();
  }

  function openSheet() {
    const item = state.current || state.detail || hero;
    const names = item ? sourceNames(item) : [];
    const lines = names.length ? names : ['自动选优'];
    $('#sheetLines').innerHTML = lines.map((name, i) => {
      const q = item?.title === '索命债' && i === 1 ? '1080P · 1.6 Mbps' : item?.title === '索命债' && i === 0 ? '1080P · 0.18 Mbps' : '自动选优';
      return `<button class="sheet-line ${name === state.selectedLine ? 'on' : ''}" data-line="${esc(name)}">
        <span class="dot"></span><span class="lname">${esc(name)}</span><span class="lq">${esc(q)}</span><span>${i === 0 ? '首选' : '备用'}</span>
      </button>`;
    }).join('');
    $('#sheetBackdrop').classList.add('show');
    $('#sheet').classList.add('open');
  }

  function closeSheet() {
    $('#sheetBackdrop').classList.remove('show');
    $('#sheet').classList.remove('open');
  }

  function showScreen(name, options = {}) {
    state.screen = name;
    $$('.screen').forEach((el) => el.classList.toggle('on', el.id === `screen-${name}`));
    $$('.tab').forEach((el) => el.classList.toggle('on', el.dataset.nav === name));
    $('#tabbar').classList.toggle('hidden', options.tab === false || ['detail', 'player', 'category'].includes(name));
    const screen = $(`#screen-${name}`);
    if (screen) screen.scrollTop = 0;
    if (name === 'me') renderMe();
    if (name === 'search') renderSearch();
  }

  function goBack() {
    if (state.screen === 'player') {
      closeSheet();
      showScreen('detail', { tab: false });
      if (state.detail) renderDetail(state.detail);
      return;
    }
    if (state.screen === 'detail' || state.screen === 'category') {
      showScreen(state.previous || 'home');
      return;
    }
    showScreen('home');
  }

  function bind() {
    document.addEventListener('click', (event) => {
      const target = event.target;
      if (!(target instanceof Element)) return;

      const nav = target.closest('[data-nav]');
      if (nav) {
        const name = nav.dataset.nav;
        if (name === 'search') openSearch();
        else showScreen(name);
        return;
      }

      const playTitle = target.closest('[data-play-title]');
      if (playTitle) {
        event.stopPropagation();
        const item = allItems.find((x) => x.title === playTitle.dataset.playTitle);
        if (item) openPlayer(item);
        return;
      }

      const category = target.closest('[data-cat]');
      if (category) {
        openCategory(category.dataset.cat);
        return;
      }

      const hot = target.closest('[data-query]');
      if (hot) {
        state.query = hot.dataset.query;
        $('#searchInput').value = state.query;
        renderSearch();
        $('#searchInput').focus();
        return;
      }

      const source = target.closest('[data-source]');
      if (source) {
        state.selectedLine = source.dataset.source;
        $$('.source-chip').forEach((el) => el.classList.toggle('on', el === source));
        toast(`已选线路：${state.selectedLine}`);
        return;
      }

      const episode = target.closest('[data-episode]');
      if (episode && state.detail) {
        $$('.episode').forEach((el) => el.classList.toggle('on', el === episode));
        openPlayer(state.detail, episode.dataset.episode);
        return;
      }

      const line = target.closest('[data-line]');
      if (line) {
        state.selectedLine = line.dataset.line;
        if (state.current) {
          $('#qualityChip').textContent = line.querySelector('.lq')?.textContent || '自动选优';
          $('#qualityWarn').textContent = '';
        }
        closeSheet();
        toast(`已切换线路：${state.selectedLine}`);
        return;
      }

      if (target.closest('[data-back]')) {
        goBack();
        return;
      }
      if (target.closest('[data-player-back]')) {
        goBack();
        return;
      }
      if (target.closest('[data-player-sheet]')) {
        openSheet();
        return;
      }

      const poster = target.closest('[data-title]');
      if (poster) {
        openDetail(poster.dataset.title);
        return;
      }

      const menu = target.closest('[data-menu]');
      if (menu) {
        const kind = menu.dataset.menu;
        if (kind === 'history') {
          if (state.history.length) openDetail(state.history[state.history.length - 1]);
          else toast('还没有观看记录');
        } else if (kind === 'favorites') {
          const first = [...state.favorites][0];
          if (first) openDetail(first);
          else toast('还没有收藏，点心形试试');
        } else if (kind === 'sources') {
          toast('22 条源 · 12 条 App 订阅 · 6 个快源已返回');
        } else if (kind === 'settings') {
          toast('正式版：自动选优 / 只选高清 / 仅 Wi-Fi');
        } else {
          toast('影视仓 0.2 · 交互原型');
        }
        return;
      }
    });

    $('#heroPlay').addEventListener('click', (event) => {
      event.stopPropagation();
      if (hero) openPlayer(hero);
    });
    $('#heroDetail').addEventListener('click', (event) => {
      event.stopPropagation();
      if (hero) openDetail(hero.title);
    });
    $('#detailPlay').addEventListener('click', () => {
      if (state.detail) openPlayer(state.detail);
    });
    $('#detailFav').addEventListener('click', () => {
      if (state.detail) toggleFavorite(state.detail.title);
    });
    $('#detailFavText').addEventListener('click', () => {
      if (state.detail) toggleFavorite(state.detail.title);
    });
    $('#playerPlay').addEventListener('click', () => {
      state.playing = !state.playing;
      updatePlayUI();
    });
    $('#playerToggle').addEventListener('click', () => {
      state.playing = !state.playing;
      updatePlayUI();
    });
    $('#qualityChip').addEventListener('click', openSheet);
    $('#sheetClose').addEventListener('click', closeSheet);
    $('#sheetBackdrop').addEventListener('click', closeSheet);
    $('#searchInput').addEventListener('input', (event) => {
      state.query = event.target.value;
      renderSearch();
    });
    $('#searchClear').addEventListener('click', () => {
      state.query = '';
      $('#searchInput').value = '';
      renderSearch();
      $('#searchInput').focus();
    });

    const chips = unique(allItems.map((x) => x.title)).slice(0, 6);
    $('#hotChips').innerHTML = chips.map((t) => `<button class="hot-chip" data-query="${esc(t)}">${esc(t)}</button>`).join('');

    document.addEventListener('keydown', (event) => {
      if (event.key === 'Escape') {
        closeSheet();
        if (state.screen !== 'home') goBack();
      }
    });
  }

  async function init() {
    $('#previewUrl').textContent = location.host || 'localhost:8904';
    $('#auditLink').href = `${location.protocol}//${location.hostname}:8905/source-audit.html`;
    try {
      DATA = await (await fetch('data.json', { cache: 'no-store' })).json();
      allItems = DATA.sections.flatMap((section) => section.items.map((item) => ({ ...item, catName: section.name })));
      if (!allItems.length) throw new Error('数据为空');
      renderHome();
      renderSearch();
      renderMe();
      bind();
    } catch (error) {
      $('#heroTitle').textContent = '原型数据没加载';
      $('#heroMeta').textContent = '先启动 8903 预览，再刷新这一页。';
      $('#homeSections').innerHTML = `<div class="empty-state"><b>缺少 data.json</b>${esc(error.message)}</div>`;
      window.__errors.push(String(error));
    }
  }

  init();
})();
