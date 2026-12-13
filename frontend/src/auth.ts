// Prisijungimo, registracijos ir prisijungimo svečiu puslapiai (juos pateikia AuthPageController).
// Prisijungimas siunčia formą į Spring Security, registracija kviečia POST /api/register,
// prisijungimas svečiu kviečia /api/join-requests.

const params = new URLSearchParams(location.search);
const byId = <T extends HTMLElement>(id: string) => document.getElementById(id) as T | null;

// ---------- rodyti / slėpti slaptažodį ----------

const SVG = 'http://www.w3.org/2000/svg';

function eyeIcon(crossed: boolean): SVGSVGElement {
    const svg = document.createElementNS(SVG, 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('fill', 'none');
    svg.setAttribute('stroke', 'currentColor');
    svg.setAttribute('stroke-width', '2');
    svg.setAttribute('stroke-linecap', 'round');
    svg.setAttribute('aria-hidden', 'true');
    const parts = ['M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12z', 'M12 9a3 3 0 1 0 0 6 3 3 0 1 0 0-6z'];
    if (crossed) parts.push('M4 4l16 16');
    for (const d of parts) {
        const path = document.createElementNS(SVG, 'path');
        path.setAttribute('d', d);
        svg.append(path);
    }
    return svg;
}

/** Kiekvienas slaptažodžio laukas gauna savo akies mygtuką, visada matomą (ne tik rašant pirmą kartą). */
function addPasswordToggles() {
    document.querySelectorAll<HTMLInputElement>('input[type="password"]').forEach(input => {
        const wrap = document.createElement('div');
        wrap.className = 'password-wrap';
        input.replaceWith(wrap);
        const eye = document.createElement('button');
        eye.type = 'button'; // ne formos submit mygtukas
        eye.className = 'eye';
        const show = (visible: boolean) => {
            input.type = visible ? 'text' : 'password';
            eye.setAttribute('aria-pressed', String(visible));
            eye.setAttribute('aria-label', visible ? 'Slėpti slaptažodį' : 'Rodyti slaptažodį');
            eye.replaceChildren(eyeIcon(visible));
        };
        eye.addEventListener('click', () => {
            show(input.type === 'password');
            input.focus();
        });
        wrap.append(input, eye);
        show(false);
    });
}

addPasswordToggles();

// ---------- prisijungimas ----------

// Po nesėkmingo prisijungimo Spring Security nukreipia į /login?error, o atsijungus į /login?logout.
byId('login-error')?.toggleAttribute('hidden', !params.has('error'));
byId('logged-out')?.toggleAttribute('hidden', !params.has('logout') || params.has('error'));
byId('registered')?.toggleAttribute('hidden', !params.has('registered') || params.has('error'));

// Mūsų pačių pranešimai po laukais (kaip registracijoje ir prisijungime svečiu), ne naršyklės angliškas burbulas; pačią formą
// naršyklė vis tiek siunčia į Spring Security.
const loginForm = byId<HTMLFormElement>('login-form');
loginForm?.addEventListener('submit', event => {
    const username = byId<HTMLInputElement>('username')!;
    const password = byId<HTMLInputElement>('password')!;
    showFieldError(username, username.value.trim() ? null : 'Įvesk vartotojo vardą.');
    showFieldError(password, password.value ? null : 'Įvesk slaptažodį.');
    if (loginForm.querySelector('[aria-invalid="true"]')) {
        event.preventDefault();
    }
});

/** XSRF-TOKEN slapukas išduodamas kartu su puslapiu (AuthPageController paprašo žetono). */
function csrfToken(): string {
    const match = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
    return match ? decodeURIComponent(match[1]) : '';
}

// ---------- registracija ----------

function showFieldError(input: HTMLInputElement, message: string | null) {
    const error = byId<HTMLParagraphElement>(`${input.id}-error`);
    input.setAttribute('aria-invalid', String(message !== null));
    if (message === null) {
        input.removeAttribute('aria-describedby');
    } else {
        input.setAttribute('aria-describedby', `${input.id}-error`);
    }
    if (error) {
        error.textContent = message ?? '';
        error.hidden = message === null;
    }
}

const registerForm = byId<HTMLFormElement>('register-form');
registerForm?.addEventListener('submit', async event => {
    event.preventDefault();
    const username = byId<HTMLInputElement>('reg-username')!;
    const password = byId<HTMLInputElement>('reg-password')!;
    const repeat = byId<HTMLInputElement>('reg-repeat')!;
    const notice = byId<HTMLParagraphElement>('register-notice')!;

    showFieldError(username, /^[A-Za-z0-9_.-]{3,32}$/.test(username.value.trim()) ? null
        : 'Naudok 3–32 lotyniškas raides (be ą, č, ę…), skaitmenis, taškus, brūkšnelius ar pabraukimus.');
    const passwordBytes = new TextEncoder().encode(password.value).length;
    showFieldError(password, password.value.length < 8 ? 'Slaptažodis per trumpas: reikia bent 8 simbolių.'
        : passwordBytes > 72 ? 'Slaptažodis per ilgas: daugiausia 72 baitai (lietuviška raidė užima 2).' : null);
    showFieldError(repeat, !repeat.value ? 'Pakartok slaptažodį.'
        : repeat.value === password.value ? null : 'Slaptažodžiai nesutampa.');
    const valid = registerForm.querySelectorAll('[aria-invalid="true"]').length === 0;

    notice.hidden = true;
    if (!valid) return;

    const submit = registerForm.querySelector<HTMLButtonElement>('button[type=submit]')!;
    submit.disabled = true;
    try {
        const response = await fetch('/api/register', {
            method: 'POST',
            headers: {'Content-Type': 'application/json', 'X-XSRF-TOKEN': csrfToken()},
            body: JSON.stringify({username: username.value.trim(), password: password.value}),
        });
        if (response.status === 201) {
            location.href = '/login?registered';
            return;
        }
        if (response.status === 409) {
            showFieldError(username, 'Toks vartotojo vardas jau užimtas.');
        } else {
            notice.textContent = response.status === 403
                ? 'Sesija baigėsi. Perkrauk puslapį ir pabandyk dar kartą.'
                : 'Registracija nepavyko. Patikrink laukus ir pabandyk dar kartą.';
            notice.hidden = false;
        }
    } catch {
        notice.textContent = 'Nepavyksta pasiekti serverio. Pabandyk dar kartą.';
        notice.hidden = false;
    } finally {
        submit.disabled = false;
    }
});

// ---------- prisijungimas svečiu ----------
// POST /api/join-requests, tada kas 2 s tikriname būseną su pačios užklausos žetonu (X-Join-Token).
// Kai savininkas priima, /claim šią naršyklę paverčia prisijungusia svečio sesija.

type JoinState = 'form' | 'waiting' | 'approved' | 'declined' | 'expired';
type JoinStatus = 'PENDING' | 'APPROVED' | 'DECLINED' | 'CANCELLED' | 'EXPIRED' | 'CLAIMED';
const JOIN_STATES: JoinState[] = ['form', 'waiting', 'approved', 'declined', 'expired'];
const POLL_MS = 2000;

interface JoinRequest {
    id: number;
    token: string;
    expiresAt: string;
    name: string;
    code: string;
}

const joinForm = byId<HTMLFormElement>('join-form');
let request: JoinRequest | null = null;
let countdownTimer: number | undefined;
let pollTimer: number | undefined;

async function joinApi(method: string, path: string, body?: unknown): Promise<Response> {
    const headers: Record<string, string> = {'Content-Type': 'application/json', 'X-XSRF-TOKEN': csrfToken()};
    if (request) headers['X-Join-Token'] = request.token;
    return fetch(path, {method, headers, body: body === undefined ? undefined : JSON.stringify(body)});
}

function showJoinState(state: JoinState) {
    document.querySelectorAll<HTMLElement>('section[data-state]').forEach(section => {
        section.hidden = section.dataset.state !== state;
    });
    window.clearInterval(countdownTimer);
    window.clearTimeout(pollTimer);
    if (state === 'waiting') {
        startCountdown(request ? Date.parse(request.expiresAt) : Date.now() + 5 * 60 * 1000);
        if (request) pollTimer = window.setTimeout(poll, POLL_MS);
    }
    document.querySelector<HTMLElement>(`section[data-state="${state}"] h1`)?.focus();
}

function startCountdown(end: number) {
    const label = byId<HTMLElement>('countdown')!;
    const tick = () => {
        const left = Math.max(0, end - Date.now());
        const seconds = Math.ceil(left / 1000);
        label.textContent = `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;
        if (left === 0) showJoinState('expired');
    };
    tick();
    countdownTimer = window.setInterval(tick, 250);
}

function fillWaiting(name: string, code: string) {
    // textContent, niekada innerHTML: vardą įveda anoniminis lankytojas
    byId<HTMLElement>('waiting-name')!.textContent = name;
    byId<HTMLElement>('waiting-code')!.textContent = code;
}

async function poll() {
    if (!request) return;
    try {
        const response = await joinApi('GET', `/api/join-requests/${request.id}`);
        if (!response.ok) {
            showJoinState('form');
            return;
        }
        const {status} = await response.json() as { status: JoinStatus };
        if (status === 'APPROVED') {
            showJoinState('approved');
            await claim();
        } else if (status === 'DECLINED') {
            showJoinState('declined');
        } else if (status === 'EXPIRED') {
            showJoinState('expired');
        } else if (status === 'CANCELLED') {
            showJoinState('form');
        } else {
            pollTimer = window.setTimeout(poll, POLL_MS);
        }
    } catch {
        pollTimer = window.setTimeout(poll, POLL_MS); // tinklo trikdis: laukiame toliau
    }
}

/** Priimta: serveris šią naršyklę prijungia kaip svečią; tada atidaroma lenta iš kvietimo nuorodos. */
async function claim() {
    if (!request) return;
    const response = await joinApi('POST', `/api/join-requests/${request.id}/claim`);
    if (!response.ok) {
        showJoinState('form');
        return;
    }
    const {boardId} = await response.json() as { boardId?: number };
    location.href = boardId ? `/#board=${boardId}` : '/';
}

async function sendRequest(name: string, code: string) {
    const name_ = byId<HTMLInputElement>('guest-name')!;
    const code_ = byId<HTMLInputElement>('guest-code')!;
    const board = Number(params.get('board')) || undefined;
    request = null;
    const response = await joinApi('POST', '/api/join-requests', {name, code, boardId: board});
    if (response.status === 201) {
        const created = await response.json() as { id: number; token: string; expiresAt: string };
        request = {...created, name, code};
        fillWaiting(name, code.toLowerCase());
        showJoinState('waiting');
        return;
    }
    showJoinState('form');
    if (response.status === 404) {
        showFieldError(code_, 'Toks kvietimo kodas nerastas. Pasitikslink jį su savininku.');
    } else if (response.status === 409) {
        showFieldError(name_, 'Šis vardas priklauso registruotam vartotojui. Pasirink kitą.');
    } else if (response.status === 400) {
        showFieldError(name_, 'Naudok 2–32 raides, skaitmenis ar tarpus.');
    } else if (response.status === 429) {
        showFieldError(code_, 'Šiai erdvei laukia per daug prašymų. Pabandyk po kelių minučių.');
    } else {
        showFieldError(code_, response.status === 403
            ? 'Sesija baigėsi. Perkrauk puslapį ir pabandyk dar kartą.'
            : 'Kažkas nepavyko. Pabandyk dar kartą.');
    }
}

if (joinForm) {
    const name = byId<HTMLInputElement>('guest-name')!;
    const code = byId<HTMLInputElement>('guest-code')!;

    // Kvietimo nuoroda turi kodą (ir lentą): /join?code=k7f2-x9qa&board=5
    code.value = params.get('code') ?? '';
    name.addEventListener('input', () => showFieldError(name, null));
    code.addEventListener('input', () => showFieldError(code, null));

    joinForm.addEventListener('submit', event => {
        event.preventDefault();
        showFieldError(name, name.value.trim() ? null : 'Įvesk savo vardą.');
        showFieldError(code, code.value.trim() ? null : 'Įvesk kvietimo kodą, kurį gavai iš erdvės savininko.');
        const firstInvalid = joinForm.querySelector<HTMLInputElement>('[aria-invalid="true"]');
        if (firstInvalid) {
            firstInvalid.focus();
            return;
        }
        sendRequest(name.value.trim(), code.value.trim())
            .catch(() => showFieldError(code, 'Nepavyksta pasiekti serverio. Pabandyk dar kartą.'));
    });

    byId('cancel-request')?.addEventListener('click', () => {
        const cancelling = request;
        showJoinState('form');
        if (cancelling) joinApi('DELETE', `/api/join-requests/${cancelling.id}`).catch(() => undefined);
        request = null;
    });
    byId('send-again')?.addEventListener('click', () => {
        const previous = request;
        if (previous) sendRequest(previous.name, previous.code).catch(() => showJoinState('form'));
        else showJoinState('form');
    });

    // Dizaino patikra be serverio: /join?preview=waiting|approved|declined|expired
    const preview = params.get('preview') as JoinState | null;
    if (preview && JOIN_STATES.includes(preview)) {
        fillWaiting('Tom', 'k7f2-x9qa');
        showJoinState(preview);
    }
}

export {};
