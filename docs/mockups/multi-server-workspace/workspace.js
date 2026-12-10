// All workspace data belongs to this example. Order is stored separately from identity.
const programs = {
  source: ['head src/main.rs', 'fn main() {', '    run_workspace();', '}'],
  zsh: ['git status --short --branch', '## main...origin/main', ' M src/workspace.rs'],
  test: ['cargo test --quiet', 'running 12 tests', '............', 'test result: ok. 12 passed'],
  logs: ['tail -f service.log', '10:21:04  info  connected', '10:21:07  info  ready'],
  build: ['task build', 'Compiling workspace…'],
  htop: ['uptime', 'up 4 days, 17:26', 'load average: 0.24, 0.31, 0.26'],
};
const pane = (id, name, program, working = false) => ({ id, name, program, working, type: 'pane', icon: 'terminal' });
const tab = (id, name, ...children) => ({ id, name, children, type: 'tab', icon: 'tab' });
const session = (id, name, ...children) => ({ id, name, children, type: 'session', icon: 'folder' });
const server = (id, name, icon, tint, online, ...children) =>
  ({ id, name, children, icon, tint, online, type: 'server' });

const root = { id: 'workspace', name: 'Workspace', type: 'root', children: [
  server('studio', 'Studio Mac', 'monitor', 'fern', true,
    session('development', 'Development',
      tab('editor', 'Editor', pane('source', 'Source', 'source'), pane('shell', 'Shell', 'zsh'), pane('tests', 'Tests', 'test')),
      tab('services', 'Services', pane('dev-log', 'Service log', 'logs'), pane('dev-build', 'Build', 'build'))),
    session('tooling', 'Tooling', tab('toolbox', 'Tools', pane('tool-shell', 'Shell', 'zsh'))),
    session('notes', 'Notes', tab('writing', 'Writing', pane('journal', 'Journal', 'source')))),
  server('forge', 'Build box', 'server', 'iris', true,
    session('release', 'Release',
      tab('pipeline', 'Pipeline', pane('compile', 'Compile', 'build', true), pane('verify', 'Tests', 'test')),
      tab('artifacts', 'Artifacts', pane('artifact-shell', 'Shell', 'zsh'))),
    session('staging', 'Staging', tab('deploy', 'Deploy', pane('staging-log', 'Service log', 'logs')))),
  server('homelab', 'Homelab', 'cpu', 'ochre', true,
    session('operations', 'Operations',
      tab('health', 'Health', pane('monitor', 'System monitor', 'htop'), pane('system-log', 'System log', 'logs')))),
  server('field', 'Field kit', 'laptop', 'slate', false,
    session('travel', 'Travel', tab('offline-tab', 'Console', pane('saved-shell', 'Shell', 'zsh')))),
] };

const nodes = new Map();
const parents = new Map();
function indexTree(node, parent) {
  nodes.set(node.id, node);
  if (parent) parents.set(node.id, parent);
  for (const child of node.children ?? []) indexTree(child, node);
}
indexTree(root);
const childType = { root: 'servers', server: 'sessions', session: 'tabs', tab: 'panes' };
const storageKey = 'concertina-multi-server-workspace-order-v1';
function loadOrders() {
  try {
    const saved = JSON.parse(localStorage.getItem(storageKey));
    return saved && typeof saved === 'object' && !Array.isArray(saved) ? saved : {};
  }
  catch { return {}; }
}
let orders = loadOrders();
function children(parent) {
  const saved = orders[parent.id];
  if (!Array.isArray(saved)) return parent.children;
  const siblings = new Map(parent.children.map(node => [node.id, node]));
  return [...new Set([...saved, ...siblings.keys()])].filter(id => siblings.has(id)).map(id => siblings.get(id));
}
function saveOrders() {
  try { localStorage.setItem(storageKey, JSON.stringify(orders)); }
  catch { /* The current review still works when browser storage is unavailable. */ }
}
function path(node) {
  const result = [];
  for (let n = node; n && n !== root; n = parents.get(n.id)) result.unshift(n);
  return result;
}

const $ = selector => document.querySelector(selector);
const browser = $('#browser');
const top = $('#top');
const search = $('#search');
const dialog = $('#organizer');
const sheet = dialog.querySelector('.sheet');
const inlineEditor = $('#inline-editor');
const list = $('#order-list');
const icon = (name, cls = '') => `<svg class="icon ${cls}" aria-hidden="true"><use href="#i-${name}"/></svg>`;
const glyph = node => `<span class="glyph ${node.tint ? 'glyph-' + node.tint : ''}">${icon(node.icon)}</span>`;
const titleCase = value => value[0].toUpperCase() + value.slice(1);
const count = (n, label) => `${n} ${label}${n === 1 ? '' : 's'}`;
const divider = '<span class="divider" aria-hidden="true">·</span>';
const labels = nodes => nodes.map(n => n.name).join(' / ');
const connected = node => path(node)[0].online;
const isWorking = node => node.working || node.children?.some(isWorking);
const activity = node => isWorking(node) ? '<span class="activity">Working</span>' : '';
let concept = 'outline';
let scope = root;
let expanded = new Set();
let activePane = nodes.get('source');
let preview = null;
let returnTo = null;
let searchOrigin = null;
let draft = null;
let drag = null;

function describe(node) {
  if (node === root) return `${count(root.children.length, 'server')} · ${root.children.filter(n => n.online).length} connected`;
  if (node.type === 'pane') return node === activePane ? 'Current pane' : node.program;
  if (node.type === 'server') {
    const status = node.online ? 'Connected' : 'Offline';
    return `<span class="status-dot ${node.online ? '' : 'offline'}"></span>${status} ${divider} ${count(node.children.length, 'session')}`;
  }
  if (node.type === 'session') return `${count(node.children.length, 'tab')} ${divider} ${count(node.children.flatMap(n => n.children).length, 'pane')}`;
  return count(node.children.length, 'pane');
}
function codeSample(node) {
  const [command, ...output] = programs[node.program];
  return `<span class="command">$ ${command}</span>\n${output.join('\n')}`;
}
function resumeCard() {
  return `<button class="current-card" data-preview="${activePane.id}" aria-label="Open current pane, ${activePane.name}">
    <span class="current-label">${icon('terminal')}Current pane</span>
    <strong class="current-title">${activePane.name}</strong>
    <span class="current-path">${labels(path(activePane).slice(0, -1))}</span>
    <span class="corner-arrow">${icon('arrow')}</span></button>`;
}
function listHeading(parent) {
  const name = childType[parent.type];
  const n = parent.children.length;
  const canReorder = n > 1 && (parent === root || parent.type === 'server' || connected(parent));
  return `<div class="list-head"><h3>${titleCase(name)}<span class="count">${n}</span></h3>
    ${canReorder ? `<button class="reorder-link" data-reorder="${parent.id}" aria-label="Reorder ${name} in ${parent.name}">${icon('move')}Reorder</button>` : ''}</div>`;
}
function paneTiles(parent) {
  return `<div class="pane-strip" aria-label="Panes in ${parent.name}">${children(parent).map(node =>
    `<button class="pane-tile ${node === activePane ? 'current' : ''}" data-preview="${node.id}" aria-label="Open ${node.name} pane">
      <span class="tile-title">${icon('terminal')}${node.name}${activity(node)}</span><span class="code">${codeSample(node)}</span></button>`
  ).join('')}</div>`;
}
function group(parent) {
  const heading = listHeading(parent);
  if (parent.type === 'tab' && concept === 'outline') return heading + paneTiles(parent);
  const serverGrid = concept === 'focus' && parent === root;
  return heading + `<div class="row-stack ${serverGrid ? 'server-grid' : ''}">${children(parent).map(node => {
    const inline = concept === 'outline' && node.type !== 'pane';
    const open = inline && expanded.has(node.id);
    return `<div class="item"><button class="node" data-node="${node.id}" ${inline ? `aria-expanded="${open}"` : ''}>
      ${glyph(node)}<span class="node-text"><span class="node-heading"><strong class="node-name">${node.name}</strong>${activity(node)}</span>
      <span class="node-meta">${describe(node)}</span></span>${icon('right', 'disclosure')}</button>
      ${open ? `<div class="branch">${group(node)}</div>` : ''}</div>`;
  }).join('')}</div>`;
}
function matchesFor(query) {
  const words = query.toLowerCase().trim().split(/\s+/);
  return [...nodes.values()].filter(node => {
    if (node.type !== 'pane') return false;
    const text = (labels(path(node)) + ' ' + node.program).toLowerCase();
    return words.every(word => text.includes(word));
  });
}
function results(query) {
  const matches = matchesFor(query);
  const heading = `<div class="list-head"><h3>Matching panes<span class="count">${matches.length}</span></h3></div>`;
  if (!matches.length) return heading + '<p class="empty">No panes match. Try a server, session, tab, or pane name.</p>';
  return heading + `<div class="row-stack">${matches.map(node =>
    `<button class="result" data-preview="${node.id}"><span class="node-name">${icon('terminal')}${node.name}</span>
    <span class="node-meta">${labels(path(node).slice(0, -1))}${connected(node) ? '' : ' · Offline'}</span></button>`
  ).join('')}</div>`;
}
function paneView(node) {
  return `<div class="terminal-view"><div class="terminal-bar">${icon('terminal')}${node.program}</div>
    <pre class="code">${codeSample(node)}</pre></div>`;
}
function render() {
  const node = preview ?? scope;
  const ancestry = [root, ...path(node)].slice(0, -1);
  const crumbs = ancestry.map(ancestor => preview ? ancestor.name :
    `<button data-scope="${ancestor.id}">${ancestor.name}</button>`).join(icon('right'));
  const subtitle = preview ? (connected(node) ? 'Current pane' : 'Saved preview · Server offline') : describe(node);
  top.innerHTML = `${crumbs ? `<div class="crumbs">${crumbs}</div>` : ''}
    <div class="topline">${node === root ? '' : `<button class="small-btn" data-back aria-label="Back">${icon('back')}</button>`}
    <h2 tabindex="-1">${node.name}</h2></div><p class="totals">${subtitle} ${node === root ? '' : activity(node)}</p>`;
  $('#search-box').hidden = Boolean(preview);
  $('#clear').hidden = !search.value;
  if (preview) browser.innerHTML = paneView(preview);
  else if (search.value.trim()) browser.innerHTML = results(search.value);
  else browser.innerHTML = (scope === root ? resumeCard() : '') + group(scope);
}
function clearQuery() {
  search.value = '';
  searchOrigin = null;
}
function goToScope(node) {
  const from = scope;
  clearQuery();
  preview = null;
  scope = node;
  render();
  browser.scrollTop = 0;
  const previousRow = browser.querySelector(`[data-node="${from.id}"]`);
  (previousRow ?? top.querySelector('h2')).focus({ preventScroll: true });
  previousRow?.scrollIntoView({ block: 'nearest' });
}
function openPane(node, trigger) {
  returnTo = { selector: trigger.matches('[data-node]') ? `[data-node="${node.id}"]` :
    trigger.matches('.current-card') ? '.current-card' : `[data-preview="${node.id}"]:not(.current-card)`,
    scroll: browser.scrollTop };
  preview = node;
  if (connected(node)) activePane = node;
  render();
  browser.scrollTop = 0;
  top.querySelector('h2').focus({ preventScroll: true });
}
function back() {
  if (!preview) return goToScope(parents.get(scope.id) ?? root);
  preview = null;
  render();
  browser.scrollTop = returnTo.scroll;
  browser.querySelector(returnTo.selector)?.focus({ preventScroll: true });
}
function toggleNode(node, trigger) {
  if (node.type === 'pane') return openPane(node, trigger);
  if (concept === 'focus') return goToScope(node);
  if (expanded.has(node.id)) expanded.delete(node.id);
  else expanded.add(node.id);
  render();
  browser.querySelector(`[data-node="${node.id}"]`).focus({ preventScroll: true });
}
$('#app').addEventListener('click', event => {
  const button = event.target.closest('button');
  if (!button) return;
  if (button.hasAttribute('data-back')) back();
  if (button.dataset.scope) goToScope(nodes.get(button.dataset.scope));
  if (button.dataset.node) toggleNode(nodes.get(button.dataset.node), button);
  if (button.dataset.preview) openPane(nodes.get(button.dataset.preview), button);
  if (button.dataset.reorder) openOrganizer(nodes.get(button.dataset.reorder), button);
});
function updateQuery() {
  if (searchOrigin === null && search.value) searchOrigin = browser.scrollTop;
  render();
  browser.scrollTop = search.value ? 0 : searchOrigin ?? 0;
  if (!search.value) searchOrigin = null;
}
search.addEventListener('input', updateQuery);
$('#clear').addEventListener('click', () => {
  search.value = '';
  updateQuery();
  search.focus();
});
document.querySelector('.concepts').addEventListener('change', event => {
  if (draft) finishOrganizer(false, false);
  concept = event.target.value;
  scope = root;
  preview = null;
  clearQuery();
  expanded.clear();
  render();
  browser.scrollTop = 0;
});

function fitDialog() {
  const rect = $('.screen').getBoundingClientRect();
  const viewport = window.visualViewport;
  const top = Math.max(rect.top, viewport?.offsetTop ?? 0);
  const bottom = Math.min(rect.bottom, viewport ? viewport.offsetTop + viewport.height : innerHeight);
  dialog.style.setProperty('--frame-top', top + 'px');
  dialog.style.setProperty('--frame-left', rect.left + 'px');
  dialog.style.setProperty('--frame-width', rect.width + 'px');
  dialog.style.setProperty('--frame-height', Math.max(0, bottom - top) + 'px');
}
function renderOrder(focusId, direction = 1) {
  list.innerHTML = draft.ids.map((id, index) => {
    const node = nodes.get(id);
    return `<li class="order-row" data-row="${id}"><span class="handle" aria-hidden="true">${icon('grip')}</span>
      <span class="node-name">${node.name}</span>
      <button class="mover" data-step="-1" aria-label="Move ${node.name} up" ${index === 0 ? 'disabled' : ''}>${icon('up')}</button>
      <button class="mover" data-step="1" aria-label="Move ${node.name} down" ${index === draft.ids.length - 1 ? 'disabled' : ''}>${icon('down')}</button></li>`;
  }).join('');
  if (focusId) {
    const row = list.querySelector(`[data-row="${focusId}"]`);
    (row.querySelector(`[data-step="${direction}"]:enabled`) ?? row.querySelector('button:enabled'))?.focus({ preventScroll: true });
  }
}
function openOrganizer(parent, trigger) {
  draft = { parent, ids: children(parent).map(n => n.id), trigger };
  $('#sheet-path').textContent = labels(parent === root ? [root] : path(parent));
  $('#sheet-title').textContent = 'Reorder ' + childType[parent.type];
  $('#move-status').textContent = '';
  renderOrder();
  if (concept === 'focus') {
    inlineEditor.append(sheet);
    inlineEditor.hidden = false;
    $('#app').classList.add('editing');
  } else {
    $('.screen').scrollIntoView({ block: 'nearest' });
    fitDialog();
    dialog.showModal();
  }
  $('#cancel').focus({ preventScroll: true });
}
function finishOrganizer(save, restoreFocus = true) {
  stopDrag();
  const { parent, ids, trigger } = draft;
  if (save) {
    orders[parent.id] = ids;
    saveOrders();
    $('#notice').textContent = titleCase(childType[parent.type]) + ' order saved.';
  }
  if (dialog.open) dialog.close();
  else {
    dialog.append(sheet);
    inlineEditor.hidden = true;
    $('#app').classList.remove('editing');
  }
  draft = null;
  render();
  const target = trigger.isConnected ? trigger : browser.querySelector(`[data-reorder="${parent.id}"]`);
  if (restoreFocus) target?.focus({ preventScroll: true });
}
function moveTo(id, index, focus, direction) {
  const old = draft.ids.indexOf(id);
  if (index === old || index < 0 || index >= draft.ids.length) return;
  draft.ids.splice(old, 1);
  draft.ids.splice(index, 0, id);
  renderOrder(focus ? id : null, direction);
  $('#move-status').textContent = `${nodes.get(id).name}, position ${index + 1} of ${draft.ids.length}.`;
}
list.addEventListener('click', event => {
  const button = event.target.closest('button[data-step]');
  if (!button) return;
  const id = button.closest('li').dataset.row;
  const step = Number(button.dataset.step);
  moveTo(id, draft.ids.indexOf(id) + step, true, step);
});
$('#done').addEventListener('click', () => finishOrganizer(true));
$('#cancel').addEventListener('click', () => finishOrganizer(false));
dialog.addEventListener('cancel', event => { event.preventDefault(); finishOrganizer(false); });
inlineEditor.addEventListener('keydown', event => {
  if (event.key === 'Escape') finishOrganizer(false);
});
dialog.addEventListener('click', event => {
  if (event.target === dialog) finishOrganizer(false);
});
function updateOpenDialog() {
  if (dialog.open) fitDialog();
}
for (const viewport of [window, window.visualViewport]) {
  viewport?.addEventListener('resize', updateOpenDialog);
  viewport?.addEventListener('scroll', updateOpenDialog, { passive: true });
}

function markDrop() {
  let position = 0;
  const others = [...list.children].filter(row => row.dataset.row !== drag.id);
  for (const row of others) {
    row.classList.remove('drop-before', 'drop-after');
    const rect = row.getBoundingClientRect();
    if (drag.y >= rect.top + rect.height / 2) position++;
  }
  drag.position = position;
  const marker = others[position] ?? others.at(-1);
  if (position !== draft.ids.indexOf(drag.id)) marker?.classList.add(position === others.length ? 'drop-after' : 'drop-before');
}
function scrollDuringDrag() {
  const rect = list.getBoundingClientRect();
  if (drag.y < rect.top + 24) list.scrollTop -= 5;
  else if (drag.y > rect.bottom - 24) list.scrollTop += 5;
  markDrop();
  drag.frame = requestAnimationFrame(scrollDuringDrag);
}
function stopDrag() {
  if (!drag) return;
  cancelAnimationFrame(drag.frame);
  if (list.hasPointerCapture(drag.pointer)) list.releasePointerCapture(drag.pointer);
  drag = null;
  for (const row of list.children) row.classList.remove('drag-source', 'drop-before', 'drop-after');
}
list.addEventListener('pointerdown', event => {
  const handle = event.target.closest('.handle');
  if (!handle || event.button !== 0 || drag) return;
  event.preventDefault();
  const row = handle.closest('li');
  row.classList.add('drag-source');
  drag = { id: row.dataset.row, pointer: event.pointerId, y: event.clientY };
  list.setPointerCapture(event.pointerId);
  scrollDuringDrag();
});
list.addEventListener('pointermove', event => {
  if (drag?.pointer === event.pointerId) drag.y = event.clientY;
});
list.addEventListener('pointerup', event => {
  if (drag?.pointer !== event.pointerId) return;
  drag.y = event.clientY;
  markDrop();
  const { id, position } = drag;
  const rect = list.getBoundingClientRect();
  stopDrag();
  if (event.clientX >= rect.left && event.clientX <= rect.right) moveTo(id, position, false);
});
for (const event of ['pointercancel', 'lostpointercapture']) list.addEventListener(event, stopDrag);

function showTask(task, trigger) {
  if (draft) finishOrganizer(false, false);
  clearQuery();
  preview = null;
  const parent = task === 'servers' ? root : nodes.get(task === 'session' ? 'development' : 'editor');
  scope = concept === 'focus' ? parent : root;
  expanded = new Set(concept === 'outline' ? path(parent).map(n => n.id) : []);
  render();
  const target = browser.querySelector(`[data-reorder="${parent.id}"]`);
  // Keep the example on screen even when launched below the phone on a narrow viewport.
  $('.screen').scrollIntoView({ block: 'nearest' });
  target?.scrollIntoView({ block: 'center' });
  if (task === 'session') target?.focus({ preventScroll: true });
  else openOrganizer(parent, trigger);
}
document.querySelector('.tasks').addEventListener('click', event => {
  const button = event.target.closest('[data-task]');
  if (button) showTask(button.dataset.task, button);
});
$('#reset').addEventListener('click', () => {
  if (draft) finishOrganizer(false, false);
  orders = {};
  saveOrders();
  scope = root;
  expanded.clear();
  activePane = nodes.get('source');
  preview = null;
  clearQuery();
  render();
  browser.scrollTop = 0;
  $('#notice').textContent = 'Example order and workspace restored.';
});
render();
