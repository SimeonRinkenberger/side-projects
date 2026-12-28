// A stand-in for the Claude API, for testing without a key: node Tests/fake-claude.mjs
// Answers a few set requests in the documented format, and refuses requests the real API would refuse.
import http from 'node:http';
let n = 0;
const id = p => `${p}_${++n}`;
const think = () => ({ type: 'thinking', thinking: '', signature: id('sig') });
const text = t => ({ type: 'text', text: t });
const use = (name, input) => ({ type: 'tool_use', id: id('toolu'), name, input });
const sent = new Set(); // every assistant turn, exactly as sent
const minted = new Map(); // thinking signature -> everything that came before it, which has to stay the same
const before = (b, i) => JSON.stringify(sort([b.system, [...b.tools].sort((x, y) => x.name < y.name ? -1 : 1), b.messages.slice(0, i)]));

const fail = m => { throw Object.assign(new Error(m), { status: 400 }); };
function check(h, b) {
  if (h['x-api-key'] !== 'test-key') throw Object.assign(new Error('invalid x-api-key'), { status: 401 });
  if (h['anthropic-version'] !== '2026-10-21') fail('anthropic-version');
  if (b.model !== 'claude-sonnet-5-6') fail('model');
  if (b.fallbacks !== undefined && h['anthropic-beta'] !== 'server-side-fallback-2026-07-01') fail('fallbacks needs its beta header');
  if (b.thinking || b.tool_choice) fail('thinking and tool_choice stay at their defaults');
  for (const k of ['temperature', 'top_p', 'top_k']) if (k in b) fail(`${k} is not supported`);
  if (b.messages[0].role !== 'user') fail('first message must be user');
  let open = [];
  b.messages.forEach((m, i) => {
    if (m.role === 'assistant') {
      if (!sent.has(JSON.stringify(sort(m.content)))) fail(`messages.${i}: assistant turn was changed`);
      for (const t of m.content.filter(c => c.type === 'thinking')) if (minted.get(t.signature) !== before(b, i)) fail(`messages.${i}: Invalid signature in thinking block. The block is bound to a different conversation.`);
      open = m.content.filter(c => c.type === 'tool_use').map(c => c.id);
    } else {
      const got = m.content.filter(c => c.type === 'tool_result').map(c => c.tool_use_id);
      if (open.some(x => !got.includes(x)) || got.some(x => !open.includes(x))) fail(`messages.${i}: tool results don't match`);
      open = [];
    }
  });
}
const sort = x => Array.isArray(x) ? x.map(sort) : x && typeof x === 'object' ? Object.fromEntries(Object.keys(x).sort().map(k => [k, sort(x[k])])) : x;

// Works through a site by what the pages say, the way Claude would.
function usePages(said, results, tv, clicked) {
  if (!results.length) {
    const before = tv.match(/<seen>\n[^\n]*?(https?:\/\/\S+)/)?.[1];
    if (said.includes('next episode') && tv.includes('/watch/tv/') && !tv.includes('Page: Example')) return ['tool_use', [use('read_page', {})]];
    if (said.includes('shop')) return ['tool_use', [use('open_link', { url: 'http://127.0.0.1:18091/' }), use('read_page', {})]];
    return ['tool_use', [before && !said.includes('start over') ? use('open_link', { url: before }) : use('open_on_my_site', { title: 'Paradise' })]];
  }
  const page = results.at(-1).content;
  const number = l => +(page.match(new RegExp(`\\[(\\d+)\\] \\w+ ${l}`))?.[1] ?? 0);
  if (page.includes('Still loading. Read')) return ['tool_use', [use('read_page', {})]];
  if (page.includes('video still loading')) return ['tool_use', [use('read_page', {})]];
  if (page.includes('video paused')) return ['tool_use', [use('click', { number: number('paused') || +page.match(/\[(\d+)\] video/)[1] })]];
  if (page.includes('theirs to press')) return ['end_turn', [text('It’s ready. Press Buy now with the remote.')]];
  if (page.includes('private box')) return ['tool_use', [use('click', { number: 5 })]];
  if (said.includes('next episode') && !clicked) return ['tool_use', [use('click', { number: number('Next episode') })]];
  if (page.includes('video playing') || page.includes('watching')) return ['end_turn', [text(`${page.match(/Title: (.*?) - /)[1]} is playing.`)]];
  if (said.includes('shop')) {
    if (!page.includes('typed Ann')) return ['tool_use', [use('fill_box', { number: number('Name'), text: 'Ann' })]];
    if (!page.includes('chose')) return ['tool_use', [use('fill_box', { number: number('Size'), text: 'Large' })]];
    return ['tool_use', [use('fill_box', { number: number('Card'), text: '1' })]];
  }
  for (const l of ['Reject all', 'Paradise 2025', 'Episode 2']) if (number(l)) return ['tool_use', [think(), use('click', { number: number(l) })]];
  return ['end_turn', [text(`Lost on this page: ${page}`)]];
}

function answer(b) {
  const last = b.messages.at(-1);
  const users = b.messages.filter(m => m.role === 'user' && m.content.some(c => c.type === 'text'));
  const said = users.at(-1).content.at(-1).text.toLowerCase();
  const results = last.role === 'user' ? last.content.filter(c => c.type === 'tool_result') : [];
  const ok = results.length && results.every(r => !r.is_error);
  const app = l => users.at(-1).content[0].text.match(new RegExp(`${l} \\(([^)]+)\\)`))?.[1] ?? 'none';
  const search = () => {
    const s = id('srvtoolu');
    return [{ type: 'server_tool_use', id: s, name: 'web_search', input: { query: said } },
      { type: 'web_search_tool_result', tool_use_id: s, content: [{ type: 'web_search_result', url: 'https://example.org/the-martian', title: 'The Martian', encrypted_content: 'abc', page_age: null }] }];
  };
  if (said.includes('rival')) return ok ? ['end_turn', [text('Arrival is up, pick the 2016 one.')]] : ['tool_use', [think(), use('open_on_my_site', { title: 'Arrival' })]];
  if (said.includes('mars')) {
    if (last.role === 'user' && !results.length) return ['pause_turn', [think(), ...search()]]; // a long search pauses
    return ok ? ['end_turn', [{ ...text('That’s The Martian, and it’s opening now.'), citations: [{ type: 'web_search_result_location', url: 'https://example.org/the-martian', title: 'The Martian', encrypted_index: 'x', cited_text: '' }] }]]
      : ['tool_use', [use('open_link', { url: 'https://example.org/the-martian' })]];
  }
  if (said.includes('like')) return ['end_turn', [think(), text('Contact, Interstellar or Annihilation. Which one?')]];
  if (said.includes('second')) return !JSON.stringify(b.messages).includes('Interstellar') ? ['end_turn', [text('Second what?')]]
    : ok ? ['end_turn', [text('Interstellar is up.')]] : ['tool_use', [use('open_on_my_site', { title: 'Interstellar' })]];
  if (said.includes('45')) return ok ? ['end_turn', [text('YouTube is opening, and the TV turns off in 45 minutes.')]]
    : ['tool_use', [use('search_in_app', { package: app('YouTube'), query: 'lo-fi beats' }), use('sleep_timer', { minutes: 45 })]];
  if (said.includes('made up')) return results.some(r => r.is_error) ? ['end_turn', [text('I couldn’t find a real page for that.')]]
    : ['tool_use', [use('open_link', { url: 'https://example.org/not-a-real-page' })]];
  if (/paradise|shop|slow|next episode/.test(said)) return usePages(said, results, users.at(-1).content[0].text, JSON.stringify(b.messages.at(-2) ?? "").includes('"click"'));
  if (said.includes('refuse')) return ['refusal', []];
  return ['end_turn', [text('Okay.')]];
}

// A small watching site for the TV to open: a notice in the way, search results, a series, and an episode that opens without
// loading a new page. Its front page is a shop with things that aren't Claude's to press.
const html = (title, body) => `<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width"><title>${title}</title><body style="font:20px sans-serif">${body}`;
// Under /slow/ the same site is on a bad connection: its server takes its time (longer than one full wait, for the search), pages show
// a spinner before what's on them, and the video has to load and then be started.
http.createServer(async (q, r) => {
  const u = new URL(q.url, 'http://x'), slow = u.pathname.startsWith('/slow/');
  if (u.pathname === '/video') return; // never comes
  if (slow) {
    u.pathname = u.pathname.slice(5);
    await new Promise(done => setTimeout(done, u.pathname === '/search' ? 18000 : 8000));
  }
  const late = (ms, body) => `<nav><a href="/">Home</a> <a href="/">Films</a></nav><div id=app><div class="animate-spin" style="width:40px;height:40px;border:4px solid #888"></div></div>
    <script>const made = ${JSON.stringify(body).replaceAll('<', '\\x3c')};
    setTimeout(() => app.replaceChildren(document.createRange().createContextualFragment(made)), ${ms});</script>`;
  const series = first => `<h1>Paradise</h1><button>Add to list</button><div id=list></div><script>
    list.innerHTML = [1, 2, 3].map(n => '<div role=button style="height:120px" onclick="go(' + n + ')">Episode ' + n + '</div>').join('');
    function go(n) {
      history.pushState(0, '', '/watch/tv/7/1/' + n);
      document.title = 'Paradise episode ' + n + ' - Stand-in';
      document.body.innerHTML = '<video autoplay muted width=600 height=300></video><button onclick="go(' + (n + 1) + ')">Next episode</button>';
      const c = document.createElement('canvas'), g = c.getContext('2d');
      setInterval(() => g.fillRect(0, 0, 9, Math.random() * 9), 100);
      document.querySelector('video').srcObject = c.captureStream(5);
    }
    ${first ? `go(${first})` : ''}</script>`;
  let body = u.pathname === '/search' ? html('Search - Stand-in', `<div id=notice style="position:fixed;inset:0;background:#fffe;padding:80px">We value your privacy
      <button onclick="notice.remove()">Accept all</button> <button onclick="notice.remove()">Reject all</button></div>
      <a href="/series/7"><img alt="Paradise 2025 series" width=100 height=150></a> <a href="/series/8"><img alt="Death in Paradise 2011 series" width=100 height=150></a>`)
    : u.pathname.startsWith('/series/') ? html('Paradise - Stand-in', series())
    : u.pathname.startsWith('/watch/') ? html('Paradise - Stand-in', series(+u.pathname.split('/').pop()))
    : html('Shop', `<label>Name <input oninput="out.textContent='typed '+this.value"></label> <select aria-label=Size onchange="out.textContent+=', chose '+this.value"><option>Small<option>Large</select>
      <input type=password placeholder=Password value=secret-word> <input placeholder="Card number"> <button onclick="out.textContent='BOUGHT'">Buy now</button><p id=out>`);
  if (slow && u.pathname === '/search') body = html('Search - Stand-in', late(4000, '<a href="/slow/series/7">Paradise 2025 series</a>'));
  else if (slow) body = html('Paradise - Stand-in', late(3000, '<div role=button onclick="go()">Episode 2</div>') + `<script>
    function go() {
      history.pushState(0, '', '/slow/watch/tv/7/1/2');
      document.title = 'Paradise episode 2 - Stand-in';
      app.innerHTML = '<video muted preload=auto src="/video" width=600 height=300 onclick="this.play()"></video>';
      const v = app.firstChild, c = document.createElement('canvas'), g = c.getContext('2d');
      setInterval(() => g.fillRect(0, 0, 9, Math.random() * 9), 100);
      setTimeout(() => { v.removeAttribute('src'); v.srcObject = c.captureStream(5); }, 6000);
    }</script>`);
  r.writeHead(200, { 'content-type': 'text/html' });
  r.end(body);
}).listen(18091, '127.0.0.1');

http.createServer((q, r) => {
  let body = '';
  q.on('data', d => body += d).on('end', async () => {
    const reply = (status, j) => { r.writeHead(status, { 'content-type': 'application/json' }); r.end(JSON.stringify(j)); };
    try {
      if (q.url.startsWith('/v1/models/')) return q.headers['x-api-key'] === 'test-key' ? reply(200, { id: 'claude-sonnet-5-6' }) : reply(401, { type: 'error', error: { type: 'authentication_error', message: 'invalid x-api-key' } });
      const b = JSON.parse(body);
      check(q.headers, b);
      const [stop_reason, content] = answer(b);
      sent.add(JSON.stringify(sort(content)));
      for (const t of content.filter(c => c.type === 'thinking')) minted.set(t.signature, before(b, b.messages.length));
      console.log(stop_reason, JSON.stringify(content.map(c => c.name ?? c.text ?? c.type)));
      if (process.env.SLOW) await new Promise(done => setTimeout(done, +process.env.SLOW)); // ms, to see what a long job does
      reply(200, { id: id('msg'), type: 'message', role: 'assistant', model: b.model, content, stop_reason, usage: { input_tokens: 1, output_tokens: 1 } });
    } catch (e) {
      console.log('REFUSED', e.message);
      reply(e.status ?? 500, { type: 'error', error: { type: 'invalid_request_error', message: e.message } });
    }
  });
}).listen(18090, '127.0.0.1', () => console.log('fake Claude on 18090'));
