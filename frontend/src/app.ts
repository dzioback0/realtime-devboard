// Realtime DevBoard web client. All user content is rendered with textContent / value (never innerHTML).

type ElementType = 'TEXT' | 'SHAPE' | 'CODE' | 'ARROW';

interface ExecutionResult {
    status: string;
    stdout: string;
    stderr: string;
    exitCode: number | null;
    durationMs: number;
    message: string;
}

interface BoardElement {
    id: number;
    type: ElementType;
    x: number;
    y: number;
    width: number;
    height: number;
    content: string | null;
    shape: string | null;
    endX: number | null;
    endY: number | null;
    startId: number | null;
    endId: number | null;
    lastRun: ExecutionResult | null;
    /** Layer, higher on top; the server picks it (see bringToFront). */
    z: number;
    /** CODE only. */
    language: CodeLanguage | null;
}

/** The caller's role in a workspace; the server decides what each role may do (403 otherwise). */
type Role = 'OWNER' | 'GUEST';
const ROLE_LABEL: Record<Role, string> = {OWNER: 'Savininkas', GUEST: 'Svečias'};
/** The workspace's plan: its run limits (FREE 5 s / 1 at a time, PRO 7 s / 2) are enforced by the server. */
type Plan = 'FREE' | 'PRO';

interface BoardView {
    id: number;
    name: string;
    workspaceId: number;
    workspaceName: string;
    role: Role;
    plan: Plan;
    /** Only the owner gets it; null for everyone else. */
    inviteCode: string | null;
    /** Guests see only boards shared with them; new boards are hidden. */
    guestVisible: boolean;
    /** Workspace setting (owner): guests may run code too. */
    guestsMayRun: boolean;
    elements: BoardElement[];
}

interface WorkspaceView {
    id: number;
    name: string;
    role: Role;
    plan: Plan;
    boards: { id: number; name: string }[];
}

interface WaitingGuest {
    id: number;
    name: string;
    createdAt: string;
}

type BoardEvent = { type: 'upsert'; element: BoardElement } | { type: 'delete'; id: number };

const $ = <T extends HTMLElement>(id: string) => document.getElementById(id) as T;
const boardEl = $<HTMLElement>('board');
const errorEl = $<HTMLElement>('error');
const select = $<HTMLSelectElement>('board-select');

let current: BoardView | null = null;
let socket: WebSocket | null = null;
const elements = new Map<number, BoardElement>();
const nodes = new Map<number, HTMLElement>();
const pendingSaves = new Map<number, number>();
const running = new Set<number>(); // code blocks this client is running right now
const dragging = new Set<number>(); // elements this client is moving or resizing right now
/** Arrows are always drawn above boxes, so a connector never disappears under a code block. */
const ARROW_LAYERS = 1_000_000_000;

function csrfToken(): string {
    const match = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
    return match ? decodeURIComponent(match[1]) : '';
}

async function api<T>(method: string, path: string, body?: unknown): Promise<T> {
    const response = await fetch(path, {
        method,
        headers: {'Content-Type': 'application/json', 'X-XSRF-TOKEN': csrfToken()},
        body: body === undefined ? undefined : JSON.stringify(body),
    });
    if (response.status === 401) {
        location.href = '/login';
    }
    if (!response.ok) {
        let reason = '';
        try {
            reason = (await response.json()).message ?? '';
        } catch {
            // not our JSON error body (e.g. Spring Security's 403): the status alone decides the text
        }
        throw new ApiError(response.status, reason, path);
    }
    return (response.status === 204 ? undefined : await response.json()) as T;
}

/** A refused request: the HTTP status and the server's reason (see ApiErrors.java). */
class ApiError extends Error {
    constructor(readonly status: number, readonly reason: string, readonly path: string) {
        super(`${status} ${reason}`);
    }
}

/** "1 programą", "2 programas", "10 programų" */
function programs(n: number): string {
    const one = n % 10, tens = n % 100;
    if (one === 1 && tens !== 11) return `${n} programą`;
    if (one >= 2 && (tens < 10 || tens > 20)) return `${n} programas`;
    return `${n} programų`;
}

/** What the person sees: plain Lithuanian, what happened and what to do (not a status code or JSON). */
function humanError(e: unknown): string {
    if (typeof e === 'string') return e; // already written for people
    if (!(e instanceof ApiError)) return 'Nepavyko susisiekti su serveriu. Patikrink ryšį ir pabandyk dar kartą.';
    const {status, reason, path} = e;
    const plan = reason.match(/plan allows (\d+)/);
    if (status === 429 && plan) {
        return `Tavo planas leidžia vykdyti ${programs(Number(plan[1]))} vienu metu. Palauk, kol kuri nors baigsis.`;
    }
    if (status === 429) return 'Serveris šiuo metu užimtas: vykdoma per daug programų. Pabandyk po kelių sekundžių.';
    if (status === 413) return 'Kodas per ilgas: daugiausia 64 KiB.';
    if (status === 400 && reason === 'Code is empty') return 'Kodo blokas tuščias: įrašyk programą.';
    if (status === 400) return 'Netinkami duomenys: pakeitimas neišsaugotas.';
    if (status === 403 && path.endsWith('/run')) return 'Svečiai šioje erdvėje negali vykdyti kodo. Paprašyk savininko tai leisti.';
    if (status === 403) return 'Neturi teisės šiam veiksmui. Jei ilgai nebuvai aktyvus, perkrauk puslapį.';
    if (status === 404) return 'Nerasta: lenta ar elementas ištrinti, arba prie jų nebeturi prieigos.';
    if (status === 409) return 'Kažkas jau pasikeitė. Perkrauk puslapį.';
    if (status >= 500) return 'Serverio klaida. Pabandyk dar kartą.';
    return `Nepavyko (klaida ${status}).`;
}

let errorTimer: number | undefined;

function showError(e: unknown) {
    console.error(e); // the technical details stay available for debugging
    errorEl.textContent = humanError(e);
    window.clearTimeout(errorTimer);
    errorTimer = window.setTimeout(() => errorEl.textContent = '', 10_000);
}

// ---------- syntax colours for code blocks ----------
// A transparent <textarea> (where you type) lies exactly over a <pre> with the same text in coloured <span>s.
// Own tiny tokenizer instead of a library: no bundler or CDN needed, and every token is plain textContent (no HTML).

/** Same names as the server's Language enum. */
type CodeLanguage = 'JAVA' | 'PYTHON';

const NUMBER = String.raw`(\b0[xX][0-9a-fA-F_]+\b|\b\d[\d_]*(?:\.\d+)?(?:[eE][+-]?\d+)?[fFdDlLjJ]?\b)`;
const WORD = String.raw`([A-Za-z_$][\w$]*)`;
const words = (list: string) => new Set(list.split(' '));

/** Per language: one regex with one group per token kind (comment, string, meta, number, word). */
const SYNTAX: Record<CodeLanguage, {keywords: Set<string>, literals: Set<string>, token: RegExp}> = {
    JAVA: {
        keywords: words('abstract assert boolean break byte case catch char class const continue default do double else '
            + 'enum extends final finally float for goto if implements import instanceof int interface long native new '
            + 'package private protected public return short static strictfp super switch synchronized this throw throws '
            + 'transient try void volatile while var record yield sealed permits'),
        literals: words('true false null'),
        token: new RegExp([
            String.raw`(\/\/[^\n]*|\/\*[\s\S]*?(?:\*\/|(?![\s\S])))`,  // comment (an unclosed one runs to the end)
            String.raw`("(?:[^"\\\n]|\\.)*"?|'(?:[^'\\\n]|\\.)*'?)`,       // string or char
            String.raw`(@[A-Za-z_]\w*)`,                                // annotation
            NUMBER, WORD,
        ].join('|'), 'gm'),
    },
    PYTHON: {
        keywords: words('and as assert async await break class continue def del elif else except finally for from global '
            + 'if import in is lambda nonlocal not or pass raise return try while with yield match case'),
        literals: words('True False None'),
        token: new RegExp([
            String.raw`(#[^\n]*)`,                                      // comment
            // string with an optional prefix (f"", r'', b""); triple quotes may span lines, an unclosed one runs to the end
            String.raw`((?<!\w)[rRbBuUfF]{0,2}(?:"""[\s\S]*?(?:"""|(?![\s\S]))|'''[\s\S]*?(?:'''|(?![\s\S]))`
                + String.raw`|"(?:[^"\\\n]|\\.)*"?|'(?:[^'\\\n]|\\.)*'?))`,
            String.raw`(^[ \t]*@[\w.]+)`,                                // decorator
            NUMBER, WORD,
        ].join('|'), 'gm'),
    },
};

function highlightCode(code: string, language: CodeLanguage): DocumentFragment {
    const out = document.createDocumentFragment();
    const span = (cls: string, text: string) => {
        const s = document.createElement('span');
        s.className = cls;
        s.textContent = text;
        out.append(s);
    };
    let last = 0;
    const syntax = SYNTAX[language] ?? SYNTAX.JAVA;
    for (const m of code.matchAll(syntax.token)) {
        if (m.index > last) out.append(code.slice(last, m.index));
        const [token, comment, string, meta, number, word] = m;
        if (comment) span('tok-comment', token);
        else if (string) span('tok-string', token);
        else if (meta) span('tok-meta', token);
        else if (number) span('tok-number', token);
        else if (word && syntax.keywords.has(word)) span('tok-keyword', token);
        else if (word && syntax.literals.has(word)) span('tok-literal', token);
        else if (word && /^[A-Z]/.test(word)) span('tok-type', token);
        else out.append(token);
        last = m.index + token.length;
    }
    out.append(code.slice(last) + '\n'); // a trailing newline keeps the last line as tall as in the textarea
    return out;
}

/** Repaints the coloured copy under a code block's textarea. */
function paintCode(node: HTMLElement) {
    const text = node.querySelector<HTMLTextAreaElement>('textarea.code-input');
    const painted = node.querySelector<HTMLElement>('pre.highlight');
    if (!text || !painted) return;
    painted.replaceChildren(highlightCode(text.value, node.dataset.language as CodeLanguage));
    painted.scrollTop = text.scrollTop;
    painted.scrollLeft = text.scrollLeft;
}

// ---------- rendering ----------

function render(el: BoardElement) {
    elements.set(el.id, el);
    let node = nodes.get(el.id);
    if (!node) {
        node = createNode(el);
        nodes.set(el.id, node);
        boardEl.append(node);
    }
    node.style.zIndex = String((el.type === 'ARROW' ? ARROW_LAYERS : 0) + (el.z ?? 0));
    if (el.type === 'ARROW') {
        renderArrow(node, el);
        return;
    }
    Object.assign(node.style, {left: `${el.x}px`, top: `${el.y}px`, width: `${el.width}px`, height: `${el.height}px`});
    const text = node.querySelector('textarea');
    // Last write wins per element, but do not overwrite what the local user is typing right now.
    if (text && document.activeElement !== text) {
        text.value = el.content ?? '';
    }
    if (el.type === 'CODE') paintCode(node);
    if (el.type === 'SHAPE') {
        node.classList.toggle('CIRCLE', el.shape === 'CIRCLE');
    }
    if (el.type === 'CODE') {
        // While running, socket echoes still carry the previous result; keep showing RUNNING instead.
        if (!running.has(el.id)) renderConsole(node, el.lastRun);
    }
    attachedArrows(el.id).forEach(a => renderArrow(nodes.get(a.id)!, a));
}

function createNode(el: BoardElement): HTMLElement {
    const node = document.createElement('div');
    node.className = `el ${el.type}`;
    node.dataset.id = String(el.id);
    if (el.language) node.dataset.language = el.language;
    // capture: runs before the drag handlers, for a press anywhere in the element (not on its delete button)
    node.addEventListener('pointerdown', e => {
        if (!(e.target as Element).closest('.delete')) bringToFront(el.id);
    }, true);

    if (el.type === 'ARROW') {
        return createArrow(el, node);
    }
    if (el.type === 'SHAPE') {
        // Pressing the shape drags it; double-click (or Tab focus) edits the label inside.
        node.setAttribute('role', 'group');
        node.setAttribute('aria-label', el.shape === 'CIRCLE' ? 'Apskritimas' : 'Stačiakampis');
        const label = document.createElement('textarea');
        label.className = 'label';
        label.setAttribute('aria-label', 'Figūros tekstas');
        label.addEventListener('input', () => scheduleSave(el.id, {content: label.value}));
        label.addEventListener('focus', () => label.classList.add('editing'));
        label.addEventListener('blur', () => label.classList.remove('editing'));
        node.addEventListener('dblclick', () => label.focus());
        node.append(label, button('×', 'delete', () => remove(el.id), 'Pašalinti figūrą'), resizeHandle(el.id));
        enableDrag(node, el.id, 'move');
        return node;
    }

    const bar = document.createElement('div');
    bar.className = 'bar';
    const title = document.createElement('span');
    title.className = 'title';
    title.textContent = el.type !== 'CODE' ? 'Tekstas' : el.language === 'PYTHON' ? 'Python' : 'Java';
    bar.append(title);
    if (el.type === 'CODE') {
        bar.append(button('▶ Run', 'run', () => run(el.id)));
    }
    bar.append(button('×', 'delete', () => remove(el.id), 'Pašalinti'));
    enableDrag(bar, el.id, 'move');

    const text = document.createElement('textarea');
    text.spellcheck = el.type !== 'CODE';
    text.setAttribute('aria-label', title.textContent);
    text.addEventListener('input', () => scheduleSave(el.id, {content: text.value}));

    if (el.type === 'CODE') {
        text.className = 'code-input';
        text.wrap = 'off';
        const editor = document.createElement('div');
        editor.className = 'editor';
        const painted = document.createElement('pre');
        painted.className = 'highlight';
        painted.setAttribute('aria-hidden', 'true'); // screen readers read the textarea, not the copy
        editor.append(painted, text);
        node.append(bar, editor);
        text.addEventListener('input', () => paintCode(node));
        text.addEventListener('scroll', () => {
            painted.scrollTop = text.scrollTop;
            painted.scrollLeft = text.scrollLeft;
        });
        text.addEventListener('keydown', e => {
            if (e.key === 'Tab') {
                e.preventDefault();
                text.setRangeText('    ', text.selectionStart, text.selectionEnd, 'end');
                paintCode(node);
                scheduleSave(el.id, {content: text.value});
            }
        });
        const console = document.createElement('div');
        console.className = 'console';
        console.setAttribute('aria-live', 'polite');
        node.append(console);
    } else {
        node.append(bar, text);
    }
    node.append(resizeHandle(el.id));
    return node;
}

function resizeHandle(id: number): HTMLElement {
    const handle = document.createElement('div');
    handle.className = 'resize';
    enableDrag(handle, id, 'resize');
    return handle;
}

const SVG = 'http://www.w3.org/2000/svg';
const ARROW_PAD = 12; // room around the line for the head and the end handles

function svg<K extends keyof SVGElementTagNameMap>(tag: K, attrs: Record<string, string>): SVGElementTagNameMap[K] {
    const e = document.createElementNS(SVG, tag);
    for (const [k, v] of Object.entries(attrs)) e.setAttribute(k, v);
    return e;
}

/** A free arrow from (x, y) to (endX, endY): drag the line to move it, drag an end to reshape it. */
function createArrow(el: BoardElement, node: HTMLElement): HTMLElement {
    node.setAttribute('role', 'img');
    node.setAttribute('aria-label', 'Rodyklė');
    const marker = svg('marker', {id: `head-${el.id}`, viewBox: '0 0 10 10', refX: '9', refY: '5',
        markerWidth: '8', markerHeight: '8', orient: 'auto'});
    marker.append(svg('path', {d: 'M0,0 L10,5 L0,10 z'}));
    const defs = svg('defs', {});
    defs.append(marker);
    const line = svg('line', {class: 'line', 'marker-end': `url(#head-${el.id})`});
    const hit = svg('line', {class: 'hit'});
    const canvas = svg('svg', {});
    canvas.append(defs, line, hit);
    const start = document.createElement('div');
    start.className = 'handle start';
    const end = document.createElement('div');
    end.className = 'handle end';
    node.append(canvas, start, end, button('×', 'delete', () => remove(el.id), 'Pašalinti rodyklę'));
    enableDrag(hit, el.id, 'move');
    enableDrag(start, el.id, 'start');
    enableDrag(end, el.id, 'end');
    return node;
}

function renderArrow(node: HTMLElement, el: BoardElement) {
    const p = arrowPoints(el);
    const left = Math.min(p.x1, p.x2) - ARROW_PAD, top = Math.min(p.y1, p.y2) - ARROW_PAD;
    Object.assign(node.style, {left: `${left}px`, top: `${top}px`,
        width: `${Math.abs(p.x2 - p.x1) + 2 * ARROW_PAD}px`, height: `${Math.abs(p.y2 - p.y1) + 2 * ARROW_PAD}px`});
    const points = {x1: p.x1 - left, y1: p.y1 - top, x2: p.x2 - left, y2: p.y2 - top};
    node.querySelectorAll('line').forEach(l => {
        for (const [k, v] of Object.entries(points)) l.setAttribute(k, String(v));
    });
    const place = (selector: string, x: number, y: number) =>
        Object.assign(node.querySelector<HTMLElement>(selector)!.style, {left: `${x}px`, top: `${y}px`});
    place('.start', points.x1, points.y1);
    place('.end', points.x2, points.y2);
    place('.delete', (points.x1 + points.x2) / 2, (points.y1 + points.y2) / 2);
}

function button(label: string, className: string, onClick: () => void, ariaLabel?: string): HTMLButtonElement {
    const b = document.createElement('button');
    b.type = 'button';
    b.className = className;
    b.textContent = label;
    if (ariaLabel) b.setAttribute('aria-label', ariaLabel);
    b.addEventListener('click', onClick);
    return b;
}

function renderConsole(node: HTMLElement, result: ExecutionResult | null | 'RUNNING') {
    const console = node.querySelector<HTMLElement>('.console')!;
    console.replaceChildren();
    const status = document.createElement('div');
    status.className = 'status';
    if (result === null) {
        status.textContent = 'Execution Console: dar nevykdyta';
    } else if (result === 'RUNNING') {
        status.classList.add('RUNNING');
        status.textContent = 'RUNNING…';
    } else {
        status.classList.add(result.status === 'SUCCESS' ? 'SUCCESS' : 'FAILED');
        status.textContent = `${result.status} · ${result.message} · ${result.durationMs} ms`;
    }
    console.append(status);
    if (result && result !== 'RUNNING') {
        for (const [cls, text] of [['stdout', result.stdout], ['stderr', result.stderr]]) {
            if (text) {
                const pre = document.createElement('pre');
                pre.className = cls;
                pre.textContent = text;
                console.append(pre);
            }
        }
    }
}

// ---------- arrow attachment ----------

type Point = { x: number; y: number };

function anchorOf(id: number | null): BoardElement | undefined {
    const target = id == null ? undefined : elements.get(id);
    return target && target.type !== 'ARROW' ? target : undefined; // deleted target = free end
}

function attachedArrows(id: number): BoardElement[] {
    return [...elements.values()].filter(a => a.type === 'ARROW' && (a.startId === id || a.endId === id));
}

const centerOf = (e: BoardElement): Point => ({x: e.x + e.width / 2, y: e.y + e.height / 2});

/** Where the line from e's center towards `toward` crosses e's outline (ellipse for circles, else rectangle). */
function borderPoint(e: BoardElement, toward: Point): Point {
    const c = centerOf(e), dx = toward.x - c.x, dy = toward.y - c.y;
    if (dx === 0 && dy === 0) return c;
    const hw = e.width / 2, hh = e.height / 2;
    const t = e.shape === 'CIRCLE'
        ? 1 / Math.hypot(dx / hw, dy / hh)
        : Math.min(dx ? hw / Math.abs(dx) : Infinity, dy ? hh / Math.abs(dy) : Infinity);
    return {x: c.x + dx * t, y: c.y + dy * t};
}

/** Attached ends follow their element; free ends use the stored coordinates. */
function arrowPoints(el: BoardElement) {
    const a = anchorOf(el.startId), b = anchorOf(el.endId);
    const p1 = a ? centerOf(a) : {x: el.x, y: el.y};
    const p2 = b ? centerOf(b) : {x: el.endX ?? el.x, y: el.endY ?? el.y};
    const s = a ? borderPoint(a, p2) : p1, t = b ? borderPoint(b, p1) : p2;
    return {x1: s.x, y1: s.y, x2: t.x, y2: t.y};
}

/** Store the currently drawn end points, so a free (or later detached) end stays where it is seen. */
function freezeArrow(el: BoardElement) {
    const p = arrowPoints(el);
    el.x = clamp(p.x1, 0, 10_000);
    el.y = clamp(p.y1, 0, 10_000);
    el.endX = clamp(p.x2, 0, 10_000);
    el.endY = clamp(p.y2, 0, 10_000);
}

/** The non-arrow element under the pointer, if any (the dragged handle itself is skipped). */
function dropTargetAt(e: PointerEvent, arrowId: number): BoardElement | undefined {
    for (const hit of document.elementsFromPoint(e.clientX, e.clientY)) {
        const node = hit.closest<HTMLElement>('.el:not(.ARROW)');
        const id = Number(node?.dataset.id);
        if (node && id !== arrowId) return elements.get(id);
    }
    return undefined;
}

function highlightDropTarget(target: BoardElement | undefined) {
    document.querySelectorAll('.drop-target').forEach(n => n.classList.remove('drop-target'));
    if (target) nodes.get(target.id)?.classList.add('drop-target');
}

// ---------- editing ----------

// Same bounds as the server-side validation (BoardController.ElementRequest).
const clamp = (v: number, min: number, max: number) => Math.min(max, Math.max(min, Math.round(v)));

function enableDrag(target: HTMLElement | SVGElement, id: number, mode: 'move' | 'resize' | 'start' | 'end') {
    const handle = target as HTMLElement; // SVG elements have the same pointer-event API; TS cannot merge the union overloads
    handle.addEventListener('pointerdown', down => {
        const target = down.target as Element;
        if (target.closest('button, textarea.editing') || (mode === 'move' && target.closest('.resize'))) return;
        const el = elements.get(id)!;
        const isEnd = mode === 'start' || mode === 'end';
        if (el.type === 'ARROW') {
            // Dragged ends are detached; they re-attach on release over an element.
            freezeArrow(el);
            if (mode !== 'end') el.startId = null;
            if (mode !== 'start') el.endId = null;
        }
        const start = {x: el.x, y: el.y, width: el.width, height: el.height,
            endX: el.endX ?? 0, endY: el.endY ?? 0, cx: down.clientX, cy: down.clientY};
        handle.setPointerCapture(down.pointerId);
        dragging.add(id);
        const move = (e: PointerEvent) => {
            const dx = e.clientX - start.cx, dy = e.clientY - start.cy;
            if (mode === 'move' || mode === 'start') {
                el.x = clamp(start.x + dx, 0, 10_000);
                el.y = clamp(start.y + dy, 0, 10_000);
            }
            if ((mode === 'move' && el.type === 'ARROW') || mode === 'end') {
                el.endX = clamp(start.endX + dx, 0, 10_000);
                el.endY = clamp(start.endY + dy, 0, 10_000);
            }
            if (mode === 'resize') {
                el.width = clamp(start.width + dx, 20, 4_000);
                el.height = clamp(start.height + dy, 20, 4_000);
            }
            render(el);
            if (isEnd) highlightDropTarget(dropTargetAt(e, id));
        };
        const up = (e: PointerEvent) => {
            handle.removeEventListener('pointermove', move);
            handle.removeEventListener('pointerup', up);
            dragging.delete(id);
            if (isEnd) {
                const target = dropTargetAt(e, id);
                highlightDropTarget(undefined);
                if (mode === 'start') el.startId = target?.id ?? null;
                else el.endId = target?.id ?? null;
                freezeArrow(el);
                render(el);
            }
            save(id).catch(showError);
            // keep attached arrows' stored points current (used if their target is deleted later)
            attachedArrows(id).forEach(a => {
                freezeArrow(a);
                save(a.id).catch(showError);
            });
        };
        handle.addEventListener('pointermove', move);
        handle.addEventListener('pointerup', up);
    });
}

/** The local user is typing in this element's text, code or label right now. */
function isTyping(id: number): boolean {
    const active = document.activeElement;
    return active instanceof HTMLTextAreaElement && !!nodes.get(id)?.contains(active);
}

/** Any press on an element (title, code, console, resize corner) brings it to the front, unless it already is
 * alone on top. Local first so it feels instant; the server's number then arrives for everyone. */
function bringToFront(id: number) {
    const el = elements.get(id);
    if (!current || !el) return;
    const sameBand = (other: BoardElement) => (other.type === 'ARROW') === (el.type === 'ARROW');
    const othersTop = Math.max(0, ...[...elements.values()].filter(o => o.id !== id && sameBand(o)).map(o => o.z ?? 0));
    if ((el.z ?? 0) > othersTop) return;
    el.z = othersTop + 1;
    render(el);
    api<BoardElement>('POST', `/api/boards/${current.id}/elements/${id}/front`).catch(showError);
}

function scheduleSave(id: number, change: Partial<BoardElement>) {
    Object.assign(elements.get(id)!, change);
    clearTimeout(pendingSaves.get(id));
    pendingSaves.set(id, window.setTimeout(() => save(id).catch(showError), 400));
}

async function save(id: number) {
    clearTimeout(pendingSaves.get(id));
    pendingSaves.delete(id);
    const el = elements.get(id);
    if (!el || !current) return;
    const {type, x, y, width, height, content, shape, endX, endY, startId, endId} = el;
    await api('PUT', `/api/boards/${current.id}/elements/${id}`,
        {type, x, y, width, height, content, shape, endX, endY, startId, endId});
}

const STARTER_CODE: Record<CodeLanguage, string> = {
    JAVA: 'public class Main {\n    public static void main(String[] args) {\n        System.out.println("Hello");\n    }\n}\n',
    PYTHON: 'def main():\n    print("Hello")\n\n\nmain()\n',
};

async function add(type: ElementType, shape?: string, language: CodeLanguage = 'JAVA') {
    if (!current) return;
    const size = type === 'CODE' ? {width: 460, height: 300}
        : shape === 'CIRCLE' ? {width: 120, height: 120} : {width: 200, height: 100};
    const content = type === 'CODE' ? STARTER_CODE[language] : '';
    const offset = 20 * (elements.size % 10);
    const x = 60 + offset, y = 60 + offset;
    const body = type === 'ARROW'
        ? {type, x, y, width: 20, height: 20, content, endX: x + 160, endY: y}
        : {type, x, y, ...size, content, shape: type === 'SHAPE' ? shape : null,
            language: type === 'CODE' ? language : null};
    render(await api<BoardElement>('POST', `/api/boards/${current.id}/elements`, body));
}

async function remove(id: number) {
    if (!current) return;
    await api('DELETE', `/api/boards/${current.id}/elements/${id}`).catch(showError);
    drop(id);
}

function drop(id: number) {
    const arrows = attachedArrows(id);
    nodes.get(id)?.remove();
    nodes.delete(id);
    elements.delete(id);
    arrows.forEach(a => renderArrow(nodes.get(a.id)!, a)); // now free at their last saved points
}

async function run(id: number) {
    const node = nodes.get(id);
    if (!current || !node) return;
    const runButton = node.querySelector<HTMLButtonElement>('.run')!;
    runButton.disabled = true;
    running.add(id);
    renderConsole(node, 'RUNNING');
    try {
        await save(id); // the server runs the saved code
        const result = await api<ExecutionResult>('POST', `/api/boards/${current.id}/elements/${id}/run`);
        elements.get(id)!.lastRun = result;
        renderConsole(node, result);
    } catch (e) {
        renderConsole(node, null);
        showError(e);
    } finally {
        running.delete(id);
        runButton.disabled = false;
    }
}

// ---------- boards and realtime ----------

async function openBoard(boardId: number) {
    socket?.close();
    socket = null;
    const board = await api<BoardView>('GET', `/api/boards/${boardId}`);
    current = board;
    // Only hides what the role cannot do; the server enforces it anyway
    document.body.dataset.role = board.role;
    document.body.dataset.guestsRun = String(board.guestsMayRun);
    $<HTMLElement>('guest-visible-box').hidden = board.role === 'GUEST';
    $<HTMLInputElement>('guest-visible').checked = board.guestVisible;
    $<HTMLElement>('guests-run-box').hidden = board.role !== 'OWNER';
    $<HTMLInputElement>('guests-run').checked = board.guestsMayRun;
    $<HTMLElement>('role').textContent = ROLE_LABEL[board.role];
    $<HTMLElement>('plan').textContent = board.plan;
    const planSwitch = $<HTMLButtonElement>('plan-switch');
    planSwitch.hidden = board.role !== 'OWNER';
    planSwitch.textContent = board.plan === 'FREE' ? 'Pereiti į PRO' : 'Pereiti į FREE';
    showOwnerTools(board);
    location.hash = `board=${board.id}`;
    select.value = String(board.id);
    boardEl.replaceChildren();
    elements.clear();
    nodes.clear();
    board.elements.forEach(render);
    connect(board.id);
}

function connect(boardId: number) {
    const live = $<HTMLElement>('live');
    const ws = new WebSocket(`${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}/ws/boards/${boardId}`);
    socket = ws;
    ws.onopen = () => live.classList.add('on');
    ws.onmessage = message => {
        const event = JSON.parse(message.data) as BoardEvent;
        if (event.type === 'upsert') {
            const local = elements.get(event.element.id);
            if (local && dragging.has(local.id)) {
                // Our own echo of an earlier save (or the bring-to-front) must not pull the element back to an
                // old position while it is being dragged: take only the layer; the drop saves the position.
                local.z = event.element.z;
                render(local);
            } else {
                // An older echo must not drop what is typed here but not yet saved (the save sends the map's copy).
                if (local && (pendingSaves.has(local.id) || isTyping(local.id))) event.element.content = local.content;
                render(event.element);
            }
        }
        else drop(event.id);
    };
    ws.onclose = event => {
        live.classList.remove('on');
        if (event.code === 4403 && socket === ws) { // the owner hid this board from guests
            socket = null;
            showError('Ši lenta nebebendrinama su svečiais');
            loadBoards().catch(showError);
            return;
        }
        // reconnect and resync if this is still the open board
        if (socket === ws) setTimeout(() => socket === ws && openBoard(boardId).catch(showError), 2000);
    };
}

async function loadBoards(selectId?: number) {
    const workspaces = await api<WorkspaceView[]>('GET', '/api/workspaces');
    select.replaceChildren();
    for (const ws of workspaces) {
        const group = document.createElement('optgroup');
        group.label = `${ws.name} · ${ROLE_LABEL[ws.role]}`;
        group.dataset.workspaceId = String(ws.id);
        for (const b of ws.boards) {
            group.append(new Option(b.name, String(b.id)));
        }
        select.append(group);
    }
    const fromHash = Number(new URLSearchParams(location.hash.slice(1)).get('board'));
    const listed = (id: number) => [...select.options].some(o => Number(o.value) === id);
    // a board from the address that is not in the list (hidden from guests, deleted) falls back to the first one
    const target = selectId ?? (listed(fromHash) ? fromHash : Number(select.options[0]?.value));
    if (target) {
        await openBoard(target);
        return;
    }
    socket?.close();
    socket = null;
    current = null;
    $<HTMLElement>('guest-visible-box').hidden = true;
    $<HTMLElement>('guests-run-box').hidden = true;
    elements.clear();
    nodes.clear();
    const empty = document.createElement('p');
    empty.className = 'empty-board';
    empty.textContent = 'Nėra lentų, kurias galėtum matyti. Paprašyk team\'o nario pasidalinti lenta su svečiais.';
    boardEl.replaceChildren(empty);
}

async function newBoard() {
    const group = select.selectedOptions[0]?.parentElement as HTMLOptGroupElement | undefined;
    const workspaceId = group?.dataset.workspaceId;
    if (!workspaceId) return;
    const name = prompt(`Naujos lentos pavadinimas (${group.label}):`);
    if (!name) return;
    const board = await api<{ id: number }>('POST', `/api/workspaces/${workspaceId}/boards`, {name});
    await loadBoards(board.id);
}

// ---------- guests: invite code and join requests (owner only) ----------

let requestsTimer: number | undefined;
let seenRequests = new Set<number>();

function showOwnerTools(board: BoardView) {
    const owner = board.inviteCode !== null;
    $<HTMLElement>('invite').hidden = !owner;
    $<HTMLElement>('requests').hidden = !owner;
    window.clearInterval(requestsTimer);
    if (!owner) {
        $<HTMLElement>('requests-panel').hidden = true;
        return;
    }
    $<HTMLElement>('invite-code').textContent = board.inviteCode;
    seenRequests = new Set();
    refreshRequests().catch(showError);
    // polling, not WebSocket: simple, and a few seconds of delay do not matter here
    requestsTimer = window.setInterval(() => refreshRequests().catch(() => undefined), 5000);
}

async function refreshRequests() {
    if (!current || current.inviteCode === null) return;
    const waiting = await api<WaitingGuest[]>('GET', `/api/workspaces/${current.workspaceId}/join-requests`);
    $<HTMLElement>('requests-count').textContent = String(waiting.length);
    $<HTMLElement>('requests').classList.toggle('has-requests', waiting.length > 0);
    const panel = $<HTMLElement>('requests-panel');
    panel.replaceChildren(...waiting.map(r => {
        const row = document.createElement('div');
        row.className = 'request';
        const text = document.createElement('span');
        // textContent, never innerHTML: the name was typed by an anonymous visitor
        text.textContent = `Svečias ${r.name} nori prisijungti prie ${current!.workspaceName}`;
        row.append(text,
            button('Priimti', 'accept', () => decide(r.id, 'approve').catch(showError)),
            button('Atmesti', 'decline', () => decide(r.id, 'decline').catch(showError)));
        return row;
    }));
    if (waiting.length === 0) {
        const empty = document.createElement('p');
        empty.textContent = 'Laukiančių užklausų nėra';
        panel.append(empty);
    }
    // a new request opens the panel by itself
    if (waiting.some(r => !seenRequests.has(r.id))) panel.hidden = false;
    seenRequests = new Set(waiting.map(r => r.id));
}

async function decide(id: number, action: 'approve' | 'decline') {
    await api('POST', `/api/join-requests/${id}/${action}`);
    await refreshRequests();
}

async function copyInviteLink() {
    if (!current?.inviteCode) return;
    const link = `${location.origin}/join?code=${encodeURIComponent(current.inviteCode)}&board=${current.id}`;
    // http on a LAN address is not a "secure context", so the clipboard API is missing there
    if (navigator.clipboard && window.isSecureContext) {
        await navigator.clipboard.writeText(link);
        $<HTMLButtonElement>('invite-copy').textContent = 'Nukopijuota ✓';
        window.setTimeout(() => $<HTMLButtonElement>('invite-copy').textContent = 'Kopijuoti nuorodą', 1500);
    } else {
        prompt('Nukopijuokite kvietimo nuorodą:', link);
    }
}

async function newInviteCode() {
    if (!current || !confirm('Senas kodas ir nuorodos nustos veikti. Sukurti naują kodą?')) return;
    const {inviteCode} = await api<{ inviteCode: string }>('POST', `/api/workspaces/${current.workspaceId}/invite-code`);
    current.inviteCode = inviteCode;
    $<HTMLElement>('invite-code').textContent = inviteCode;
}

/** Owner only (the server answers 403 to anyone else); applies from the next Run. */
async function setGuestVisible(visible: boolean) {
    if (!current) return;
    await api('PUT', `/api/boards/${current.id}/guest-visible`, {visible});
    current.guestVisible = visible;
}

async function setGuestsMayRun(allowed: boolean) {
    if (!current) return;
    await api('PUT', `/api/workspaces/${current.workspaceId}/guests-may-run`, {allowed});
    current.guestsMayRun = allowed;
    document.body.dataset.guestsRun = String(allowed);
}

/** Sends a switch's new state; if the server refuses, the switch goes back. */
function bindSwitch(id: string, send: (on: boolean) => Promise<void>) {
    const box = $<HTMLInputElement>(id);
    box.addEventListener('change', () => send(box.checked).catch(e => {
        box.checked = !box.checked;
        showError(e);
    }));
}

async function switchPlan() {
    if (!current) return;
    const plan: Plan = current.plan === 'FREE' ? 'PRO' : 'FREE';
    await api('PUT', `/api/workspaces/${current.workspaceId}/plan`, {plan});
    await openBoard(current.id);
}

/** Spring Security logs out only on POST with the CSRF token (a GET link would be a cross-site logout risk). */
async function logout() {
    await fetch('/logout', {method: 'POST', headers: {'X-XSRF-TOKEN': csrfToken()}});
    location.href = '/login?logout';
}

async function start() {
    $<HTMLButtonElement>('logout').addEventListener('click', () => logout().catch(showError));
    $<HTMLButtonElement>('plan-switch').addEventListener('click', () => switchPlan().catch(showError));
    bindSwitch('guest-visible', setGuestVisible);
    bindSwitch('guests-run', setGuestsMayRun);
    $<HTMLButtonElement>('invite-copy').addEventListener('click', () => copyInviteLink().catch(showError));
    $<HTMLButtonElement>('invite-new').addEventListener('click', () => newInviteCode().catch(showError));
    $<HTMLButtonElement>('requests').addEventListener('click', () => {
        const panel = $<HTMLElement>('requests-panel');
        panel.hidden = !panel.hidden;
    });
    const me = await api<{ username: string }>('GET', '/api/me');
    $<HTMLElement>('user').textContent = me.username;
    select.addEventListener('change', () => openBoard(Number(select.value)).catch(showError));
    $<HTMLButtonElement>('new-board').addEventListener('click', () => newBoard().catch(showError));
    document.querySelectorAll<HTMLButtonElement>('[data-add]').forEach(b =>
        b.addEventListener('click', () => add(b.dataset.add as ElementType, b.dataset.shape,
            b.dataset.language as CodeLanguage | undefined).catch(showError)));
    await loadBoards();
}

start().catch(showError);
