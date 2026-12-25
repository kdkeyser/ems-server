import { screen, within } from '@testing-library/react';
import { describe, expect, test } from 'vitest';
import { fakeServer } from './fakeServer';
import { open, row } from './helpers';

describe('signing in', () => {
  test('a wrong password is explained, the right one opens the app', async () => {
    fakeServer();
    const user = open('/');
    await user.type(await screen.findByLabelText(/Username/), 'koen');
    await user.type(screen.getByLabelText(/^Password/), 'nope');
    await user.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByRole('alert')).toHaveProperty('textContent', 'Wrong username or password.');

    await user.clear(screen.getByLabelText(/^Password/));
    await user.type(screen.getByLabelText(/^Password/), 'password1{Enter}');
    expect(await screen.findByRole('link', { name: /Status/ })).toBeTruthy();
  });

  test('returns to the page that was asked for', async () => {
    fakeServer();
    const user = open('/account');
    await user.type(await screen.findByLabelText(/Username/), 'Anna');
    await user.type(screen.getByLabelText(/^Password/), 'password2{Enter}');
    expect(await screen.findByRole('button', { name: 'Change password' })).toBeTruthy();
  });

  test('says so when the server cannot be reached, and can retry', async () => {
    const server = fakeServer('Koen');
    server.offline = true;
    const user = open('/');
    expect((await screen.findByRole('alert')).textContent).toContain("can't be reached");
    server.offline = false;
    await user.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByRole('link', { name: /Status/ })).toBeTruthy();
  });

  test('signing out returns to the login page', async () => {
    const server = fakeServer('Koen');
    const user = open('/account');
    await user.click(await screen.findByRole('button', { name: 'Sign out' }));
    expect(await screen.findByRole('button', { name: 'Sign in' })).toBeTruthy();
    expect(server.session).toBeUndefined();
  });

  test('an ended session returns to the login page', async () => {
    const server = fakeServer('Koen');
    const user = open('/users');
    await row('Anna');
    server.session = undefined;
    await user.click(within(await row('Anna')).getByRole('button', { name: /Remove/ }));
    await user.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Remove' }));
    expect(await screen.findByRole('button', { name: 'Sign in' })).toBeTruthy();
  });
});
