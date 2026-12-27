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
  if (said.includes('refuse')) return ['refusal', []];
  return ['end_turn', [text('Okay.')]];
}

http.createServer((q, r) => {
  let body = '';
  q.on('data', d => body += d).on('end', () => {
    const reply = (status, j) => { r.writeHead(status, { 'content-type': 'application/json' }); r.end(JSON.stringify(j)); };
    try {
      if (q.url.startsWith('/v1/models/')) return q.headers['x-api-key'] === 'test-key' ? reply(200, { id: 'claude-sonnet-5-6' }) : reply(401, { type: 'error', error: { type: 'authentication_error', message: 'invalid x-api-key' } });
      const b = JSON.parse(body);
      check(q.headers, b);
      const [stop_reason, content] = answer(b);
      sent.add(JSON.stringify(sort(content)));
      for (const t of content.filter(c => c.type === 'thinking')) minted.set(t.signature, before(b, b.messages.length));
      console.log(stop_reason, JSON.stringify(content.map(c => c.name ?? c.text ?? c.type)));
      reply(200, { id: id('msg'), type: 'message', role: 'assistant', model: b.model, content, stop_reason, usage: { input_tokens: 1, output_tokens: 1 } });
    } catch (e) {
      console.log('REFUSED', e.message);
      reply(e.status ?? 500, { type: 'error', error: { type: 'invalid_request_error', message: e.message } });
    }
  });
}).listen(18090, '127.0.0.1', () => console.log('fake Claude on 18090'));
