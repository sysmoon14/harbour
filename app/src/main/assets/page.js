// What the set-up pages share. Each has its own show(state), and calls start() once it's ready.
const $ = i => document.getElementById(i);
let key = '', state = null;
const el = (tag, props, ...kids) => { const e = Object.assign(document.createElement(tag), props); e.append(...kids.filter(k => k != null)); return e };
const said = t => el('p', {textContent: t});
const busy = e => document.activeElement === e;

async function call(path, body) {
  const r = await fetch(path, {method: body ? 'POST' : 'GET', headers: {'X-Key': key, ...(body ? {'Content-Type': 'application/json'} : {})}, body: body && JSON.stringify(body)});
  const j = await r.json();
  if (!r.ok) throw Object.assign(Error(j.error || 'Something went wrong'), {status: r.status});
  return j;
}
const why = f => f instanceof TypeError ? 'The TV isn\u2019t answering' : f.message;
let fade;
function toast(text, bad) { const t = $('toast'); t.textContent = text; t.className = 'on' + (bad ? ' bad' : ''); clearTimeout(fade); fade = setTimeout(() => t.className = '', bad ? 5000 : 1500) }
/** Saves one thing at once, and says so. */
async function set(path, body) { try { show(await call(path, body)); toast('Saved'); return true } catch (f) { toast(why(f), true); if (state) show(state); return false } }

function form(id, work) {
  $(id).addEventListener('submit', async e => {
    e.preventDefault();
    const b = e.target.querySelector('button'), x = e.target.querySelector('.err:last-of-type');
    x.textContent = ''; b.disabled = true;
    try { await work() } catch (f) { x.textContent = why(f) }
    b.disabled = false;
  });
}
function tag(id, on, yes, no) { $(id).textContent = on ? yes : no; $(id).className = 'tag' + (on ? ' on' : '') }
function options(sel, list, value) { if (!busy(sel)) sel.replaceChildren(...list.map(([v, t]) => { const o = new Option(t, v); o.selected = String(v) === String(value); return o })) }
const listed = l => l.map(m => [m.id, m.label]);
const many = (n, one) => n + ' ' + one + (n === 1 ? '' : 's');
/** Fills [id], unless it's just as it was: somebody may be on one of its buttons. */
const drawn = {};
function fill(id, from, kids) { const now = JSON.stringify(from); if (drawn[id] === now) return; drawn[id] = now; $(id).replaceChildren(...kids().filter(k => k != null)) }

const on = (id, what, work) => $(id).addEventListener(what, work);
const saves = (id, path, body) => on(id, 'change', e => { const b = body(e.target); e.target.blur(); set(path, b) });

// Coming in: with the code from the TV, or as before, or with the PIN.

const saved = {get: () => { try { return localStorage.getItem('harbour') || '' } catch { return '' } }, set: k => { try { localStorage.setItem('harbour', k) } catch { } }};
/** [first] is asked for to see whether a key is still good, and [then] runs once it's been shown. */
async function start(first, then) {
  const enter = async k => { key = k; show(await call(first)); saved.set(k); $('lock').hidden = true; $('all').hidden = false; await then() };
  form('lock', async () => enter((await call('/api/unlock', {pin: $('pin').value.trim()})).key));
  const given = location.hash.slice(1);
  if (given) history.replaceState(null, '', location.pathname);
  for (const k of [given, saved.get()]) if (k) try { return await enter(k) } catch { }
  $('lock').hidden = false; $('pin').focus();
}
/** Asks again every so often, and says when the TV has closed the page. */
function follow(path, ms) { setTimeout(async function again() { try { show(await call(path)) } catch (f) { if (f instanceof TypeError || f.status === 401) $('gone').hidden = false } setTimeout(again, ms()) }, ms()) }
