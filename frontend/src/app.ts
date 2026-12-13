// Realtime DevBoard web klientas. Visas naudotojų turinys rodomas per textContent / value (niekada per innerHTML).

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
    /** elementams iškelti į priekį (bringToFront). */
    z: number;
    /** tik kodui. */
    language: CodeLanguage | null;
}

/** Kviečiančiojo rolė darbo erdvėje; ką kiekviena rolė gali daryti, sprendžia serveris (kitaip 403). */
type Role = 'OWNER' | 'GUEST';
const ROLE_LABEL: Record<Role, string> = {OWNER: 'Savininkas', GUEST: 'Svečias'};
/** Darbo erdvės planas: jo vykdymo ribas (devboard.plans.* application.properties) užtikrina serveris. */
type Plan = 'FREE' | 'PRO';

interface BoardView {
    id: number;
    name: string;
    workspaceId: number;
    workspaceName: string;
    role: Role;
    plan: Plan;
    /** Gauna tik savininkas; visiems kitiems null. */
    inviteCode: string | null;
    /** Svečiai mato tik su jais pasidalytas lentas; naujos lentos paslėptos. */
    guestVisible: boolean;
    /** Darbo erdvės nustatymas (savininko): svečiai irgi gali vykdyti kodą. */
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
const running = new Set<number>(); // kodo blokai, kuriuos šis klientas vykdo dabar
const dragging = new Set<number>(); // elementai, kuriuos šis klientas dabar tempia arba keičia jų dydį
/** Rodyklės visada piešiamos virš blokų, kad jungtis niekada nepradingtų po kodo bloku. */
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
            // ne mūsų JSON klaidos atsakymas (pvz. Spring Security 403): tekstą lemia tik būsenos kodas
        }
        throw new ApiError(response.status, reason, path);
    }
    return (response.status === 204 ? undefined : await response.json()) as T;
}

/** Atmesta užklausa: HTTP būsena ir serverio priežastis (ApiErrors.java). */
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

/** Klaidos lietuviškai. */
function humanError(e: unknown): string {
    if (typeof e === 'string') return e; // jau parašyta žmonėms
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
    console.error(e); // techninės detalės lieka konsolėje derinimui
    errorEl.textContent = humanError(e);
    window.clearTimeout(errorTimer);
    errorTimer = window.setTimeout(() => errorEl.textContent = '', 10_000);
}

// ---------- sintaksės spalvos kodo blokams ----------
// Permatomas <textarea> (kur rašai) guli tiksliai ant <pre> su tuo pačiu tekstu spalvotuose <span>.
// Savas mažas tokenizatorius vietoj bibliotekos: nereikia bundlerio ar CDN, ir kiekvienas tokenas yra paprastas textContent (be HTML).

/** Tie patys vardai kaip serverio Language enum. */
type CodeLanguage = 'JAVA' | 'PYTHON';

const NUMBER = String.raw`(\b0[xX][0-9a-fA-F_]+\b|\b\d[\d_]*(?:\.\d+)?(?:[eE][+-]?\d+)?[fFdDlLjJ]?\b)`;
const WORD = String.raw`([A-Za-z_$][\w$]*)`;
const words = (list: string) => new Set(list.split(' '));

/** Kiekvienai kalbai: vienas regex su po grupę kiekvienai tokeno rūšiai (komentaras, eilutė, meta, skaičius, žodis). */
const SYNTAX: Record<CodeLanguage, {keywords: Set<string>, literals: Set<string>, token: RegExp}> = {
    JAVA: {
        keywords: words('abstract assert boolean break byte case catch char class const continue default do double else '
            + 'enum extends final finally float for goto if implements import instanceof int interface long native new '
            + 'package private protected public return short static strictfp super switch synchronized this throw throws '
            + 'transient try void volatile while var record yield sealed permits'),
        literals: words('true false null'),
        token: new RegExp([
            String.raw`(\/\/[^\n]*|\/\*[\s\S]*?(?:\*\/|(?![\s\S])))`,  // komentaras (neuždarytas tęsiasi iki galo)
            String.raw`("(?:[^"\\\n]|\\.)*"?|'(?:[^'\\\n]|\\.)*'?)`,       // eilutė arba simbolis
            String.raw`(@[A-Za-z_]\w*)`,                                // anotacija
            NUMBER, WORD,
        ].join('|'), 'gm'),
    },
    PYTHON: {
        keywords: words('and as assert async await break class continue def del elif else except finally for from global '
            + 'if import in is lambda nonlocal not or pass raise return try while with yield match case'),
        literals: words('True False None'),
        token: new RegExp([
            String.raw`(#[^\n]*)`,                                      // komentaras
            // eilutė su nebūtinu priešdėliu (f"", r'', b""); trigubos kabutės gali tęstis per kelias eilutes, neuždarytos tęsiasi iki galo
            String.raw`((?<!\w)[rRbBuUfF]{0,2}(?:"""[\s\S]*?(?:"""|(?![\s\S]))|'''[\s\S]*?(?:'''|(?![\s\S]))`
                + String.raw`|"(?:[^"\\\n]|\\.)*"?|'(?:[^'\\\n]|\\.)*'?))`,
            String.raw`(^[ \t]*@[\w.]+)`,                                // dekoratorius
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
    out.append(code.slice(last) + '\n'); // naujos eilutės simbolis gale, kad paskutinė eilutė būtų tokio pat aukščio kaip textarea
    return out;
}

/** Perpiešia spalvotą kopiją po kodo bloko textarea. */
function paintCode(node: HTMLElement) {
    const text = node.querySelector<HTMLTextAreaElement>('textarea.code-input');
    const painted = node.querySelector<HTMLElement>('pre.highlight');
    if (!text || !painted) return;
    painted.replaceChildren(highlightCode(text.value, node.dataset.language as CodeLanguage));
    painted.scrollTop = text.scrollTop;
    painted.scrollLeft = text.scrollLeft;
}

// ---------- piešimas ----------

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
    // Paskutinis įrašas laimi elementui, bet neperrašome to, ką vietinis naudotojas rašo būtent dabar.
    if (text && document.activeElement !== text) {
        text.value = el.content ?? '';
    }
    if (el.type === 'CODE') paintCode(node);
    if (el.type === 'SHAPE') {
        node.classList.toggle('CIRCLE', el.shape === 'CIRCLE');
    }
    if (el.type === 'CODE') {
        // Kol vykdoma, socket aidai dar neša ankstesnį rezultatą; vietoj jo toliau rodome RUNNING.
        if (!running.has(el.id)) renderConsole(node, el.lastRun);
    }
    attachedArrows(el.id).forEach(a => renderArrow(nodes.get(a.id)!, a));
}

function createNode(el: BoardElement): HTMLElement {
    const node = document.createElement('div');
    node.className = `el ${el.type}`;
    node.dataset.id = String(el.id);
    if (el.language) node.dataset.language = el.language;
    // capture: suveikia prieš tempimo apdorojimą, paspaudus bet kur elemente (ne ant jo trynimo mygtuko)
    node.addEventListener('pointerdown', e => {
        if (!(e.target as Element).closest('.delete')) bringToFront(el.id);
    }, true);

    if (el.type === 'ARROW') {
        return createArrow(el, node);
    }
    if (el.type === 'SHAPE') {
        // Paspaudus figūrą, ji tempiama; dvigubas paspaudimas (arba Tab fokusas) leidžia redaguoti užrašą viduje.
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
        painted.setAttribute('aria-hidden', 'true'); // ekrano skaitytuvai skaito textarea, ne kopiją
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
const ARROW_PAD = 12; // vieta aplink liniją rodyklės galvai ir galų rankenėlėms

function svg<K extends keyof SVGElementTagNameMap>(tag: K, attrs: Record<string, string>): SVGElementTagNameMap[K] {
    const e = document.createElementNS(SVG, tag);
    for (const [k, v] of Object.entries(attrs)) e.setAttribute(k, v);
    return e;
}

/** Laisva rodyklė nuo (x, y) iki (endX, endY): tempk liniją, kad perkeltum, tempk galą, kad pakeistum formą. */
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

// ---------- rodyklių prikabinimas ----------

type Point = { x: number; y: number };

function anchorOf(id: number | null): BoardElement | undefined {
    const target = id == null ? undefined : elements.get(id);
    return target && target.type !== 'ARROW' ? target : undefined; // ištrintas elementas = laisvas galas
}

function attachedArrows(id: number): BoardElement[] {
    return [...elements.values()].filter(a => a.type === 'ARROW' && (a.startId === id || a.endId === id));
}

const centerOf = (e: BoardElement): Point => ({x: e.x + e.width / 2, y: e.y + e.height / 2});

/** Kur linija iš e centro link `toward` kerta e kraštą (apskritimui elipsė, kitaip stačiakampis). */
function borderPoint(e: BoardElement, toward: Point): Point {
    const c = centerOf(e), dx = toward.x - c.x, dy = toward.y - c.y;
    if (dx === 0 && dy === 0) return c;
    const hw = e.width / 2, hh = e.height / 2;
    const t = e.shape === 'CIRCLE'
        ? 1 / Math.hypot(dx / hw, dy / hh)
        : Math.min(dx ? hw / Math.abs(dx) : Infinity, dy ? hh / Math.abs(dy) : Infinity);
    return {x: c.x + dx * t, y: c.y + dy * t};
}

/** Prikabinti galai seka savo elementą; laisvi galai naudoja išsaugotas koordinates. */
function arrowPoints(el: BoardElement) {
    const a = anchorOf(el.startId), b = anchorOf(el.endId);
    const p1 = a ? centerOf(a) : {x: el.x, y: el.y};
    const p2 = b ? centerOf(b) : {x: el.endX ?? el.x, y: el.endY ?? el.y};
    const s = a ? borderPoint(a, p2) : p1, t = b ? borderPoint(b, p1) : p2;
    return {x1: s.x, y1: s.y, x2: t.x, y2: t.y};
}

/** Išsaugo dabar nupieštus galų taškus, kad laisvas (ar vėliau atkabintas) galas liktų ten, kur matomas. */
function freezeArrow(el: BoardElement) {
    const p = arrowPoints(el);
    el.x = clamp(p.x1, 0, 10_000);
    el.y = clamp(p.y1, 0, 10_000);
    el.endX = clamp(p.x2, 0, 10_000);
    el.endY = clamp(p.y2, 0, 10_000);
}

/** Ne rodyklės elementas po pele, jei toks yra (pati tempiama rankenėlė praleidžiama). */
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

// ---------- redagavimas ----------

// Tos pačios ribos kaip serverio validacijoje (BoardController.ElementRequest).
const clamp = (v: number, min: number, max: number) => Math.min(max, Math.max(min, Math.round(v)));

function enableDrag(target: HTMLElement | SVGElement, id: number, mode: 'move' | 'resize' | 'start' | 'end') {
    const handle = target as HTMLElement; // SVG elementai turi tą pačią pointer įvykių API; TS negali sujungti union perkrovų
    handle.addEventListener('pointerdown', down => {
        const target = down.target as Element;
        if (target.closest('button, textarea.editing') || (mode === 'move' && target.closest('.resize'))) return;
        const el = elements.get(id)!;
        const isEnd = mode === 'start' || mode === 'end';
        if (el.type === 'ARROW') {
            // Tempiami galai atkabinami; atleidus virš elemento, jie vėl prisikabina.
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
            // prikabintų rodyklių išsaugotus taškus laikome aktualius (naudojami, jei jų elementas vėliau ištrinamas)
            attachedArrows(id).forEach(a => {
                freezeArrow(a);
                save(a.id).catch(showError);
            });
        };
        handle.addEventListener('pointermove', move);
        handle.addEventListener('pointerup', up);
    });
}

/** Vietinis naudotojas dabar rašo šio elemento tekstą, kodą ar užrašą. */
function isTyping(id: number): boolean {
    const active = document.activeElement;
    return active instanceof HTMLTextAreaElement && !!nodes.get(id)?.contains(active);
}

/** Bet koks paspaudimas ant elemento (antraštės, kodo, konsolės, dydžio kampo) iškelia jį į priekį, nebent jis jau
 * vienas viršuje. Pirma vietoje, kad atrodytų akimirksniu; tada serverio numeris ateina visiems. */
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
    arrows.forEach(a => renderArrow(nodes.get(a.id)!, a)); // dabar laisvi savo paskutiniuose išsaugotuose taškuose
}

async function run(id: number) {
    const node = nodes.get(id);
    if (!current || !node) return;
    const runButton = node.querySelector<HTMLButtonElement>('.run')!;
    runButton.disabled = true;
    running.add(id);
    renderConsole(node, 'RUNNING');
    try {
        await save(id); // serveris vykdo išsaugotą kodą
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

// ---------- lentos ir realus laikas ----------

async function openBoard(boardId: number) {
    socket?.close();
    socket = null;
    const board = await api<BoardView>('GET', `/api/boards/${boardId}`);
    current = board;
    // Tik paslepia tai, ko rolė negali daryti; serveris tai vis tiek užtikrina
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
                // Mūsų pačių ankstesnio išsaugojimo (ar iškėlimo į priekį) aidas neturi grąžinti elemento į seną
                // vietą, kol jis tempiamas: imame tik sluoksnį; vietą išsaugos paleidimas.
                local.z = event.element.z;
                render(local);
            } else {
                // Senesnis aidas neturi ištrinti to, kas čia parašyta, bet dar neišsaugota (išsaugojimas siunčia map'o kopiją).
                if (local && (pendingSaves.has(local.id) || isTyping(local.id))) event.element.content = local.content;
                render(event.element);
            }
        }
        else drop(event.id);
    };
    ws.onclose = event => {
        live.classList.remove('on');
        if (event.code === 4403 && socket === ws) { // savininkas paslėpė šią lentą nuo svečių
            socket = null;
            showError('Ši lenta nebebendrinama su svečiais');
            loadBoards().catch(showError);
            return;
        }
        // prisijungiame iš naujo ir sinchronizuojame, jei tai vis dar atidaryta lenta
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
    // lenta iš adreso, kurios nėra sąraše (paslėpta nuo svečių, ištrinta), pakeičiama pirmąja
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

// ---------- svečiai: kvietimo kodas ir prisijungimo užklausos (tik savininkui) ----------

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
    // periodinis tikrinimas, ne WebSocket: paprasta, o kelių sekundžių vėlavimas čia nesvarbus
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
        // textContent, niekada innerHTML: vardą įvedė anoniminis lankytojas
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
    // nauja užklausa pati atidaro skydelį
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
    // http per LAN adresą nėra „saugus kontekstas“, todėl ten nėra clipboard API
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

/** Tik savininkui (kitiems serveris atsako 403); galioja nuo kito Run. */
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

/** Išsiunčia naują jungiklio būseną; jei serveris atmeta, jungiklis grįžta atgal. */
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

/** Spring Security atjungia tik per POST su CSRF žetonu (GET nuoroda būtų cross-site atjungimo rizika). */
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
