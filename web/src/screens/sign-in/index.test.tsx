import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import SignIn from '.';
import type { SignInView } from '.';

const view = (overrides: Partial<SignInView>): SignInView => ({
  kind: 'CARD', title: 'Đăng nhập', brand: 'Listing Guard', heading: 'Đăng nhập', lead: null, message: null, error: null, help: null,
  csrf: { name: '_csrf', token: 'synthetic-token' }, access: null, or: null, form: null, sent: null, verify: null, refused: null,
  projects: null, demo: null, google: false, back: 'Về đăng nhập',
  foot: { languageLabel: 'Ngôn ngữ', languages: [{ code: 'vi', name: 'Tiếng Việt', href: '/login?lang=vi', current: true }] },
  ...overrides,
});

const secret = { label: 'Mật khẩu', error: null, show: 'Hiện mật khẩu', hide: 'Ẩn mật khẩu' };
const email = {
  action: '/login', label: 'Email', placeholder: 'ten@congty.com', value: '', error: null, submit: 'Đăng nhập', password: secret,
  forgot: { href: '/login/forgot', label: 'Quên mật khẩu?' },
};

afterEach(() => {
  cleanup();
  vi.useRealTimers();
});

const posted = (button: string) => {
  const form = screen.getByRole('button', { name: button }).closest('form')!;
  return { action: form.getAttribute('action'), method: form.method, data: Object.fromEntries(new FormData(form)) };
};

describe('the pages on the way in', () => {
  it('posts the address and the password to /login with the token, and keeps one primary button', () => {
    const { container } = render(<SignIn view={view({ access: { href: '/console/', label: 'Google' }, google: true, or: 'hoặc', form: email })} />);

    expect(screen.getByRole('link', { name: 'Google' }).getAttribute('href')).toBe('/console/');
    expect(screen.getByRole('link', { name: 'Quên mật khẩu?' }).getAttribute('href')).toBe('/login/forgot');
    expect(posted('Đăng nhập')).toEqual({ action: '/login', method: 'post', data: { _csrf: 'synthetic-token', email: '', password: '' } });
    expect(container.querySelectorAll('.main')).toHaveLength(1);
  });

  it('shows the password only while asked to', () => {
    render(<SignIn view={view({ form: email })} />);
    const field = screen.getByLabelText('Mật khẩu') as HTMLInputElement;

    fireEvent.click(screen.getByRole('button', { name: 'Hiện mật khẩu' }));
    expect(field.type).toBe('text');
    fireEvent.click(screen.getByRole('button', { name: 'Ẩn mật khẩu' }));
    expect(field.type).toBe('password');
  });

  it('puts the logo above one card, the address form first, then "or" and Google, with messages right under the heading', () => {
    const { container } = render(<SignIn view={view({
      message: 'Bạn đã đăng xuất.', error: 'Email hoặc mật khẩu không đúng.',
      access: { href: '/console/', label: 'Đăng nhập bằng Google' }, google: true, or: 'hoặc', form: email,
    })} />);
    const follows = (first: Element, second: Element) => Boolean(first.compareDocumentPosition(second) & Node.DOCUMENT_POSITION_FOLLOWING);
    const card = container.querySelector('.signin-card')!;
    const google = screen.getByRole('link', { name: 'Đăng nhập bằng Google' });

    expect(screen.getAllByRole('status')).toHaveLength(1);
    expect(screen.getAllByRole('alert')).toHaveLength(1);
    expect(screen.getAllByRole('heading')).toHaveLength(1);
    expect(screen.getByRole('heading').textContent).toBe('Đăng nhập');
    expect(container.querySelectorAll('.signin-card')).toHaveLength(1);
    expect(card.contains(container.querySelector('.signin-logo'))).toBe(false);
    expect(follows(container.querySelector('.signin-logo')!, card)).toBe(true);
    expect(card.contains(container.querySelector('.signin-message'))).toBe(true);
    expect(card.contains(container.querySelector('.signin-error'))).toBe(true);
    expect(follows(screen.getByRole('heading'), container.querySelector('.signin-message')!)).toBe(true);
    expect(follows(container.querySelector('.signin-message')!, screen.getByLabelText('Email'))).toBe(true);
    expect(follows(screen.getByLabelText('Mật khẩu'), screen.getByRole('link', { name: 'Quên mật khẩu?' }))).toBe(true);
    expect(follows(screen.getByRole('button', { name: 'Đăng nhập' }), container.querySelector('.signin-or')!)).toBe(true);
    expect(follows(container.querySelector('.signin-or')!, google)).toBe(true);
    expect(container.querySelector('.signin-auto-create')).toBeNull();
    expect(container.querySelector('.signin-logo')!.getAttribute('aria-label')).toBe('Listing Guard');
  });

  it('is one primary Google button under the heading when Google is the only way', () => {
    const { container } = render(<SignIn view={view({ access: { href: '/console/', label: 'Đăng nhập bằng Google' }, google: true })} />);
    const google = screen.getByRole('link', { name: 'Đăng nhập bằng Google' });

    expect(google.className).toContain('main');
    expect(container.querySelector('form')).toBeNull();
    expect(container.querySelector('.signin-or')).toBeNull();
  });

  it('shows the form without Google or the divider when only the password is on', () => {
    const { container } = render(<SignIn view={view({ form: email })} />);

    expect(container.querySelector('.signin-or')).toBeNull();
    expect(container.querySelector('.signin-google')).toBeNull();
    expect(screen.getByRole('button', { name: 'Đăng nhập' })).toBeTruthy();
  });

  it('names the wrong address field to a screen reader', () => {
    render(<SignIn view={view({ form: { ...email, value: 'sai', error: 'Email không hợp lệ' } })} />);

    const field = screen.getByLabelText('Email');
    expect(field.getAttribute('aria-invalid')).toBe('true');
    expect(document.getElementById(field.getAttribute('aria-describedby')!)!.textContent).toBe('Email không hợp lệ');
  });

  it('sets a new password only by the form of a valid link', () => {
    render(<SignIn view={view({
      kind: 'VERIFY',
      verify: { token: 'synthetic-link', submit: 'Lưu', password: { ...secret, label: 'Mật khẩu mới' }, confirm: { ...secret, label: 'Nhập lại' } },
    })} />);

    expect(posted('Lưu')).toEqual({
      action: '/login/verify', method: 'post', data: { _csrf: 'synthetic-token', token: 'synthetic-link', password: '', confirm: '' },
    });
  });

  it('counts down before it offers to send again', () => {
    vi.useFakeTimers();
    render(<SignIn view={view({
      kind: 'SENT',
      sent: { before: 'Nếu', email: 'seller@example.test', after: 'đã được thêm', notes: ['Link dùng một lần'], gmail: null, resend: 'Gửi lại',
        resendSeconds: 61, limitReached: true, waitLabel: 'Gửi lại sau', limit: 'tối đa 5 lần', other: { href: '/login', label: 'Email khác' } },
    })} />);

    const button = screen.getByRole('button', { name: 'Gửi lại' }) as HTMLButtonElement;
    expect(button.disabled).toBe(true);
    expect(screen.getByText(/Gửi lại sau 1:01/)).toBeTruthy();
    act(() => { vi.advanceTimersByTime(61_000); });
    expect(button.disabled).toBe(false);
    expect(screen.queryByText(/Gửi lại sau/)).toBeNull();
  });

  it('offers a refused identity the way out of its session', () => {
    render(<SignIn view={view({ kind: 'REFUSED', refused: { email: 'ai@example.test', copy: 'Chép email', copied: 'Đã chép', signOut: 'Đăng xuất' } })} />);

    expect(screen.getByText('ai@example.test')).toBeTruthy();
    expect(posted('Đăng xuất').action).toBe('/logout');
  });

  it('sends the chosen project', () => {
    render(<SignIn view={view({ kind: 'PROJECT', projects: [{ id: 'p-1', name: 'Alpha' }, { id: 'p-2', name: 'Beta' }] })} />);

    const button = screen.getByRole('button', { name: 'Beta' }) as HTMLButtonElement;
    expect([button.name, button.value, button.form!.getAttribute('action')]).toEqual(['project', 'p-2', '/console/start']);
  });
});
