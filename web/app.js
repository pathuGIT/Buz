const TEMPLATE = `import java.util.*;

public class Main {
    public static void main(String[] args) {
        System.out.println("Hello, Buz!");
    }
}
`;

const $ = (id) => document.getElementById(id);
const layout = $('layout');
const output = $('output');
// Buz opens this page with a secret key in the address. Keep it, then tidy the address.
const key = new URLSearchParams(location.hash.slice(1)).get('key');
if (key) {
  localStorage.setItem('buz.key', key);
  history.replaceState(null, '', location.pathname);
}
const headers = { 'X-Buz': localStorage.getItem('buz.key') ?? '' };

let editor;
let runId = 0;
let stopped = false;

// ---- Saved settings (kept in this browser) ----

const load = (key, fallback) => localStorage.getItem('buz.' + key) ?? fallback;
const save = (key, value) => localStorage.setItem('buz.' + key, value);

// ---- Console position and size ----

function dock(position) {
  layout.classList.remove('top', 'bottom', 'right', 'hidden');
  layout.classList.add(position);
  $('toggle').textContent = 'Hide';
  document.querySelectorAll('[data-dock]').forEach((b) => b.classList.toggle('active', b.dataset.dock === position));
  save('dock', position);
}

function showConsole(show) {
  layout.classList.toggle('hidden', !show);
  $('toggle').textContent = show ? 'Hide' : 'Show';
}

document.querySelectorAll('[data-dock]').forEach((b) => (b.onclick = () => dock(b.dataset.dock)));
$('toggle').onclick = () => showConsole(layout.classList.contains('hidden'));

$('splitter').onpointerdown = (down) => {
  const splitter = down.target;
  splitter.setPointerCapture(down.pointerId);
  splitter.onpointermove = (move) => {
    const box = layout.getBoundingClientRect();
    const position = load('dock', 'top');
    const share = position === 'right' ? (box.right - move.clientX) / box.width
      : position === 'bottom' ? (box.bottom - move.clientY) / box.height
      : (move.clientY - box.top) / box.height;
    const size = Math.min(80, Math.max(12, share * 100)) + '%';
    layout.style.setProperty('--size', size);
    save('size', size);
  };
  splitter.onpointerup = () => (splitter.onpointermove = null);
};

layout.style.setProperty('--size', load('size', '35%'));
dock(load('dock', 'top'));

// ---- Running code ----

function print(text, className) {
  const atBottom = output.scrollTop + output.clientHeight >= output.scrollHeight - 5;
  if (className) {
    const span = document.createElement('span');
    span.className = className;
    span.textContent = text;
    output.append(span);
  } else {
    output.append(text);
  }
  if (atBottom) output.scrollTop = output.scrollHeight;
}

function setRunning(running) {
  $('stop').disabled = !running;
  $('input').disabled = !running;
}

function setStatus(text, className = '') {
  $('status').textContent = text;
  $('status').className = className;
}

async function run() {
  if (!editor) return;
  const id = ++runId;
  stopped = false;
  showConsole(true);
  output.textContent = '';
  setStatus('Running...');
  setRunning(true);
  try {
    const response = await fetch('/run', { method: 'POST', headers, body: editor.getValue() });
    if (!response.ok) throw new Error('Server said ' + response.status);
    const reader = response.body.getReader();
    const decoder = new TextDecoder();
    let result = null;
    while (true) {
      const { value, done } = await reader.read();
      if (id !== runId) return reader.cancel(); // a newer run has taken over
      if (done) break;
      let text = decoder.decode(value, { stream: true });
      if (result === null) {
        const end = text.indexOf('\0');
        if (end >= 0) {
          result = text.slice(end + 1);
          text = text.slice(0, end);
        }
        if (text) print(text);
      } else {
        result += text;
      }
    }
    if (result === null || stopped) {
      setStatus('Stopped', 'fail');
    } else {
      const [code, ms] = result.split(',').map(Number);
      const seconds = (ms / 1000).toFixed(2) + ' s';
      if (code === 0) setStatus('Finished in ' + seconds, 'ok');
      else setStatus('Failed (exit code ' + code + ') after ' + seconds, 'fail');
    }
  } catch (error) {
    if (id !== runId) return;
    setStatus('Cannot reach Buz', 'fail');
    print('\nOpen Buz again from its desktop icon, or with start.bat.\n');
  }
  if (id === runId) setRunning(false);
}

function stop() {
  stopped = true;
  fetch('/stop', { method: 'POST', headers });
}

$('run').onclick = run;
$('stop').onclick = stop;
$('clear').onclick = () => (output.textContent = '');

$('input').onkeydown = (e) => {
  if (e.key !== 'Enter' || e.ctrlKey || e.metaKey) return;
  const line = $('input').value;
  $('input').value = '';
  print(line + '\n', 'echo');
  fetch('/input', { method: 'POST', headers, body: line });
};

// Ctrl+Enter works anywhere on the page, including inside the editor.
window.addEventListener('keydown', (e) => {
  if ((e.ctrlKey || e.metaKey) && e.key === 'Enter') {
    e.preventDefault();
    e.stopPropagation();
    if (!e.repeat) run();
  } else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 's') {
    e.preventDefault(); // save the Java file, not the web page
    e.stopPropagation();
    if (!e.repeat) saveFile(e.shiftKey);
  } else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'o') {
    e.preventDefault();
    e.stopPropagation();
    if (!e.repeat) openFile();
  }
}, true);

// ---- Menus ----

function closeMenus(except) {
  document.querySelectorAll('.panel').forEach((panel) => {
    if (panel !== except) panel.hidden = true;
  });
}

document.querySelectorAll('[data-menu]').forEach((button) => {
  button.onclick = () => {
    const panel = $(button.dataset.menu);
    closeMenus(panel);
    panel.hidden = !panel.hidden;
  };
});
// Close after choosing, clicking elsewhere, or pressing Escape.
document.addEventListener('pointerdown', (e) => {
  if (!e.target.closest('.menu')) closeMenus();
}, true);
document.addEventListener('click', (e) => {
  if (e.target.closest('.panel button')) closeMenus();
});
document.addEventListener('keydown', (e) => e.key === 'Escape' && closeMenus(), true);

// ---- New versions ----

let latest = null; // what the last check found

async function checkForUpdate(force) {
  try {
    const response = await fetch('/update', { method: 'POST', headers, body: force ? 'force' : '' });
    if (!response.ok) throw new Error();
    latest = await response.json();
  } catch (error) {
    latest = { message: 'Cannot reach Buz.' };
  }
  document.body.classList.toggle('has-update', latest.available === true);
  $('buz-button').title = latest.available ? 'A new version is available' : 'File menu';
  $('update').title = latest.available ? 'A new version is available: ' + latest.latest : 'Check for a new version';
}

$('update').onclick = async () => {
  // Already known: open the download page straight away, or the browser would block it.
  if (latest?.available) {
    window.open(latest.url, '_blank', 'noopener');
    setStatus('A new version is available: ' + latest.latest + '. Download and run Buz-Setup.exe.', 'ok');
    return;
  }
  setStatus('Checking for updates...');
  await checkForUpdate(true);
  if (latest.message) setStatus(latest.message, 'fail');
  else if (latest.available) setStatus('A new version is available: ' + latest.latest + '. Click Update again to get it.', 'ok');
  else setStatus('Buz ' + latest.current + ' is up to date', 'ok');
};

checkForUpdate(false);
setInterval(() => checkForUpdate(false), 6 * 60 * 60 * 1000);

// ---- Open and save real files ----

// Buz itself shows the Windows Open and Save windows, so this works in every browser.
let filePath = load('path', '');
let fileName = load('name', '');
let savedText = load('saved', TEMPLATE); // the code as last opened or saved
let choosing = false; // a Windows file window is open

const unsaved = () => editor.getValue() !== savedText;

function showFileName() {
  const mark = unsaved() ? ' \u25cf' : '';
  $('file-name').textContent = (fileName || 'Not saved to a file') + mark;
  $('file-name').title = unsaved() ? 'There are changes you have not saved to a file' : filePath;
}

function setFile(path, name, text) {
  filePath = path;
  fileName = name;
  savedText = text;
  save('path', path);
  save('name', name);
  save('saved', text);
  showFileName();
}

// Java wants the file named after the public class.
function suggestedName() {
  const match = editor.getValue().match(/\bpublic\s+(?:(?:final|abstract)\s+)*(?:class|record|enum|interface)\s+([\p{L}_$][\p{L}\p{N}_$]*)/u);
  return (match ? match[1] : 'Main') + '.java';
}

async function askServer(path, body, more = {}) {
  choosing = true;
  try {
    const response = await fetch(path, { method: 'POST', headers: { ...headers, ...more }, body });
    if (!response.ok) throw new Error();
    return await response.json();
  } catch (error) {
    return { message: 'Cannot reach Buz. Restart it with start.bat, then refresh.' };
  } finally {
    choosing = false;
  }
}

async function saveFile(askWhere) {
  if (!editor || choosing) return;
  const text = editor.getValue();
  if (askWhere || !filePath) setStatus('Choose where to save in the Windows window...');
  const result = await askServer('/save', text, {
    'X-File': encodeURIComponent(filePath),
    'X-Name': encodeURIComponent(suggestedName()),
    'X-Ask': askWhere ? '1' : '0',
  });
  if (result.cancelled) return setStatus('Not saved');
  if (result.message) return setStatus(result.message, 'fail');
  setFile(result.path, result.name, text);
  setStatus('Saved ' + result.path, 'ok');
}

async function openFile() {
  if (!editor || choosing) return;
  if (unsaved() && !confirm('Your changes are not saved to a file. Open another file and lose them?')) return;
  setStatus('Choose a file in the Windows window...');
  const result = await askServer('/open', '');
  if (result.cancelled) return setStatus('Ready');
  if (result.message) return setStatus(result.message, 'fail');
  editor.setValue(result.text);
  setFile(result.path, result.name, editor.getValue());
  setStatus('Opened ' + result.path, 'ok');
  editor.focus();
}

$('open').onclick = openFile;
$('save').onclick = () => saveFile(false);
$('save-as').onclick = () => saveFile(true);

// ---- Red underlines and import fixes ----

let problems = []; // the last check's errors, valid for one version of the code
let checkedVersion = 0;

async function check() {
  const model = editor.getModel();
  const version = model.getVersionId();
  let found;
  try {
    const response = await fetch('/check', { method: 'POST', headers, body: model.getValue() });
    if (!response.ok) return;
    found = await response.json();
  } catch (error) {
    return; // Buz is closed; Run will say so
  }
  if (version !== model.getVersionId()) return; // typed since; a newer check is coming
  problems = found.map((p) => ({
    ...p,
    range: monaco.Range.fromPositions(model.getPositionAt(p.start), model.getPositionAt(p.end)),
  }));
  checkedVersion = version;
  monaco.editor.setModelMarkers(model, 'buz', problems.map((p) => ({
    ...p.range,
    severity: monaco.MarkerSeverity.Error,
    message: p.imports.length ? p.message + '\nPress Alt+Enter to import.' : p.message,
  })));
}

// Where to put "import x.y.Z;": after the last import, else after the package line, else at the top.
function importEdit(model, name) {
  const lines = model.getLinesContent();
  let last = lines.findLastIndex((line) => /^\s*import\s/.test(line));
  let after = '';
  if (last < 0) {
    last = lines.findIndex((line) => /^\s*package\s/.test(line));
    if (last < 0) return { range: new monaco.Range(1, 1, 1, 1), text: 'import ' + name + ';\n\n' };
    after = '\n';
  }
  const column = model.getLineMaxColumn(last + 1);
  return { range: new monaco.Range(last + 1, column, last + 1, column), text: '\n' + after + 'import ' + name + ';' };
}

function setUpImportFix() {
  monaco.languages.registerCodeActionProvider('java', {
    provideCodeActions(model, range) {
      const actions = [];
      const seen = new Set();
      if (model.getVersionId() === checkedVersion) {
        for (const problem of problems) {
          if (!monaco.Range.areIntersectingOrTouching(problem.range, range)) continue;
          for (const name of problem.imports) {
            if (seen.has(name)) continue;
            seen.add(name);
            actions.push({
              title: 'Import ' + name,
              kind: 'quickfix',
              isPreferred: actions.length === 0,
              edit: { edits: [{ resource: model.uri, versionId: checkedVersion, textEdit: importEdit(model, name) }] },
            });
          }
        }
      }
      return { actions, dispose() {} };
    },
  });
  editor.addCommand(monaco.KeyMod.Alt | monaco.KeyCode.Enter, () => {
    editor.getAction('editor.action.quickFix').run();
  });
}

// ---- Right-click: generate constructors, getters and setters ----

async function generate(kind) {
  const model = editor.getModel();
  const version = model.getVersionId();
  const selection = editor.getSelection();
  let result;
  try {
    const response = await fetch('/generate', {
      method: 'POST',
      headers: {
        ...headers,
        'X-Kind': kind,
        'X-From': model.getOffsetAt(selection.getStartPosition()),
        'X-To': model.getOffsetAt(selection.getEndPosition()),
      },
      body: model.getValue(),
    });
    if (!response.ok) throw new Error('Server said ' + response.status);
    result = await response.json();
  } catch (error) {
    result = { message: 'Cannot reach Buz. Restart it with start.bat.' };
  }
  if (version !== model.getVersionId()) return; // typed since; the position is no longer right
  if (result.message) {
    editor.getContribution('editor.contrib.messageController').showMessage(result.message, editor.getPosition());
    return;
  }
  const at = model.getPositionAt(result.at);
  editor.pushUndoStop();
  editor.executeEdits('generate', [{ range: monaco.Range.fromPositions(at), text: result.text }]);
  editor.pushUndoStop();
  editor.revealLineInCenterIfOutsideViewport(at.lineNumber + 1);
}

function setUpGenerateMenu() {
  const choices = [
    ['getters', 'Generate Getters'],
    ['setters', 'Generate Setters'],
    ['both', 'Generate Getters and Setters'],
    ['constructor', 'Generate Constructor'],
    ['noargs', 'Generate No-Argument Constructor'],
  ];
  choices.forEach(([kind, label], order) => {
    editor.addAction({
      id: 'buz.' + kind,
      label,
      contextMenuGroupId: '0_generate',
      contextMenuOrder: order,
      run: () => generate(kind),
    });
  });
}

// ---- Autocomplete ----

function setUpAutocomplete() {
  const kinds = monaco.languages.CompletionItemKind;
  const icons = { method: kinds.Method, field: kinds.Field, variable: kinds.Variable, class: kinds.Class, keyword: kinds.Keyword, package: kinds.Module };
  monaco.languages.registerCompletionItemProvider('java', {
    triggerCharacters: ['.'],
    async provideCompletionItems(model, position) {
      const word = model.getWordUntilPosition(position);
      const range = new monaco.Range(position.lineNumber, word.startColumn, position.lineNumber, position.column);
      // No suggestions while typing inside text or a comment.
      const before = model.getLineContent(position.lineNumber).slice(0, position.column - 1);
      const code = before.replace(/"(\\.|[^"\\])*"|'(\\.|[^'\\])*'/g, '');
      if (/["']|\/\//.test(code)) return { suggestions: [] };
      let found;
      try {
        const response = await fetch('/complete', {
          method: 'POST',
          headers: { ...headers, 'X-From': model.getOffsetAt(position) },
          body: model.getValue(),
        });
        found = await response.json();
      } catch (error) {
        return { suggestions: [] };
      }
      return {
        incomplete: true, // ask again as more is typed
        suggestions: found.map((item) => {
          const full = item.kind === 'class' && item.detail.includes('.') ? item.detail : '';
          // A class from another package also needs its import line.
          const needsImport = full && !full.startsWith('java.lang.')
            && !model.getValue().includes('import ' + full + ';')
            && !model.getValue().includes('import ' + full.slice(0, full.lastIndexOf('.')) + '.*;');
          return {
            label: { label: item.label, detail: item.kind === 'method' ? item.detail : '', description: item.kind === 'method' ? '' : item.detail },
            kind: icons[item.kind],
            insertText: item.insert,
            insertTextRules: monaco.languages.CompletionItemInsertTextRule.InsertAsSnippet,
            range,
            sortText: ({ variable: '0', field: '1', method: '1', keyword: '2', package: '2', class: '3' })[item.kind] + item.label,
            additionalTextEdits: needsImport ? [importEdit(model, full)] : [],
          };
        }),
      };
    },
  });
}

// ---- Editor ----

require.config({ paths: { vs: 'vendor/vs' } });
require(['vs/editor/editor.main'], () => {
  // Short words that expand into common Java code.
  const snippets = {
    sout: 'System.out.println($0);',
    psvm: 'public static void main(String[] args) {\n\t$0\n}',
    fori: 'for (int ${1:i} = 0; ${1:i} < ${2:n}; ${1:i}++) {\n\t$0\n}',
    scan: 'Scanner ${1:in} = new Scanner(System.in);$0',
  };
  monaco.languages.registerCompletionItemProvider('java', {
    provideCompletionItems(model, position) {
      const word = model.getWordUntilPosition(position);
      // Not after a dot: "text.sout" means nothing.
      if (model.getLineContent(position.lineNumber)[word.startColumn - 2] === '.') return { suggestions: [] };
      const range = new monaco.Range(position.lineNumber, word.startColumn, position.lineNumber, word.endColumn);
      return {
        suggestions: Object.entries(snippets).map(([label, insertText]) => ({
          label,
          insertText,
          range,
          kind: monaco.languages.CompletionItemKind.Snippet,
          insertTextRules: monaco.languages.CompletionItemInsertTextRule.InsertAsSnippet,
        })),
      };
    },
  });

  editor = monaco.editor.create($('editor'), {
    value: load('code', TEMPLATE),
    language: 'java',
    theme: 'vs-dark',
    automaticLayout: true,
    fontSize: 14,
    minimap: { enabled: false },
    wordBasedSuggestions: 'off',
    fixedOverflowWidgets: true,
  });
  let checkTimer;
  editor.onDidChangeModelContent(() => {
    save('code', editor.getValue());
    showFileName();
    clearTimeout(checkTimer);
    checkTimer = setTimeout(check, 600);
  });
  setUpImportFix();
  setUpGenerateMenu();
  setUpAutocomplete();
  check();
  showFileName();
  editor.focus();

  $('reset').onclick = () => {
    if (!confirm('Replace your code with the starter class? (Ctrl+Z brings it back.)')) return;
    // executeEdits keeps the old code in the undo history.
    editor.executeEdits('reset', [{ range: editor.getModel().getFullModelRange(), text: TEMPLATE }]);
    setFile('', '', TEMPLATE); // forget the old file, so that Save cannot overwrite it
    editor.focus();
  };
});
