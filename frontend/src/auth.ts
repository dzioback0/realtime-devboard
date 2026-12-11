// Log in, Register and Join as a guest pages (served by AuthPageController).
// Only the log-in form talks to the server for now; registration and join requests are UI only
// until their REST endpoints exist.

const params = new URLSearchParams(location.search);
const byId = <T extends HTMLElement>(id: string) => document.getElementById(id) as T | null;

// ---------- log in ----------

// Spring Security redirects to /login?error after a failed log-in and to /login?logout after logging out.
byId('login-error')?.toggleAttribute('hidden', !params.has('error'));
byId('logged-out')?.toggleAttribute('hidden', !params.has('logout') || params.has('error'));

// ---------- register ----------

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
registerForm?.addEventListener('submit', event => {
    event.preventDefault();
    const username = byId<HTMLInputElement>('reg-username')!;
    const password = byId<HTMLInputElement>('reg-password')!;
    const repeat = byId<HTMLInputElement>('reg-repeat')!;
    const notice = byId<HTMLParagraphElement>('register-notice')!;

    showFieldError(username, username.value.trim() ? null : 'Enter a username.');
    showFieldError(password, password.value.length >= 8 ? null : 'Password is too short. Use at least 8 characters.');
    showFieldError(repeat, repeat.value === password.value ? null : 'Passwords do not match.');
    const valid = registerForm.querySelectorAll('[aria-invalid="true"]').length === 0;

    // TODO: POST /api/register once the endpoint exists ("This username is already taken." comes from the server).
    notice.textContent = valid ? 'Registration is not connected to the server yet. No account was created.' : '';
    notice.hidden = !valid;
});

// ---------- join as a guest ----------

type JoinState = 'form' | 'waiting' | 'approved' | 'declined' | 'expired';
const JOIN_STATES: JoinState[] = ['form', 'waiting', 'approved', 'declined', 'expired'];
const REQUEST_LIFETIME_MS = 5 * 60 * 1000;

const joinForm = byId<HTMLFormElement>('join-form');
let countdownTimer: number | undefined;

function showJoinState(state: JoinState) {
    document.querySelectorAll<HTMLElement>('section[data-state]').forEach(section => {
        section.hidden = section.dataset.state !== state;
    });
    window.clearInterval(countdownTimer);
    if (state === 'waiting') startCountdown();
    document.querySelector<HTMLElement>(`section[data-state="${state}"] h1`)?.focus();
}

function startCountdown() {
    const label = byId<HTMLElement>('countdown')!;
    const end = Date.now() + REQUEST_LIFETIME_MS;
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
    // textContent, never innerHTML: the name is typed by an anonymous visitor
    byId<HTMLElement>('waiting-name')!.textContent = name;
    byId<HTMLElement>('waiting-code')!.textContent = code;
}

if (joinForm) {
    const name = byId<HTMLInputElement>('guest-name')!;
    const code = byId<HTMLInputElement>('guest-code')!;

    // An invite link can carry the code: /join?code=k7f2-x9qa
    code.value = params.get('code') ?? '';
    name.addEventListener('input', () => showFieldError(name, null));
    code.addEventListener('input', () => showFieldError(code, null));

    joinForm.addEventListener('submit', event => {
        event.preventDefault();
        showFieldError(name, name.value.trim() ? null : 'Enter your name to continue.');
        showFieldError(code, code.value.trim() ? null : 'Enter the invite code from the workspace owner.');
        const firstInvalid = joinForm.querySelector<HTMLInputElement>('[aria-invalid="true"]');
        if (firstInvalid) {
            firstInvalid.focus();
            return;
        }
        // TODO: POST /api/join-requests and poll its status; until then the waiting screen is local only.
        fillWaiting(name.value.trim(), code.value.trim().toLowerCase());
        showJoinState('waiting');
    });

    byId('cancel-request')?.addEventListener('click', () => showJoinState('form'));
    byId('send-again')?.addEventListener('click', () => showJoinState('waiting'));

    // Design check: /join?preview=waiting|approved|declined|expired shows that state with sample data.
    const preview = params.get('preview') as JoinState | null;
    if (preview && JOIN_STATES.includes(preview)) {
        fillWaiting('Tom', 'k7f2-x9qa');
        showJoinState(preview);
    }
}

export {};
