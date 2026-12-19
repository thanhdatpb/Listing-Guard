// The pages on the way in (UX-7). They work without this file: it counts down to the next send with the seconds the server gave, and copies the
// address that was refused. It sits in /brand/ because a person who is not signed in loads it.
(() => {
  const wait = document.querySelector('[data-resend-seconds]');
  if (wait) {
    const button = document.querySelector('[data-resend]');
    const clock = wait.querySelector('[data-resend-clock]');
    // the end is fixed once, so a tab in the background counts the same seconds
    const end = Date.now() + Number(wait.dataset.resendSeconds) * 1000;
    let timer;
    const tick = () => {
      const left = Math.max(0, Math.ceil((end - Date.now()) / 1000));
      clock.textContent = `${Math.floor(left / 60)}:${String(left % 60).padStart(2, '0')}`;
      wait.hidden = left === 0;
      button.disabled = left > 0;
      if (left === 0) clearInterval(timer);
    };
    timer = setInterval(tick, 1000);
    tick();
  }

  for (const eye of document.querySelectorAll('[data-reveal]')) {
    const input = document.getElementById(eye.dataset.reveal);
    const show = eye.getAttribute('aria-label');
    eye.hidden = false;
    eye.addEventListener('click', () => {
      const reveal = input.type === 'password';
      input.type = reveal ? 'text' : 'password';
      eye.setAttribute('aria-pressed', String(reveal));
      eye.setAttribute('aria-label', reveal ? eye.dataset.hide : show);
    });
  }

  const copy = document.querySelector('[data-copy]');
  if (copy && navigator.clipboard) {
    const done = document.querySelector('[data-copied]');
    copy.hidden = false;
    copy.addEventListener('click', () => {
      navigator.clipboard.writeText(copy.dataset.copy).then(() => { done.textContent = done.dataset.copied; });
    });
  }
})();
