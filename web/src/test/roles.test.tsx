import { screen } from '@testing-library/react';
import { describe, expect, test } from 'vitest';
import { fakeServer } from './fakeServer';
import { language, open } from './helpers';

describe('what each role sees', () => {
  test('a normal user sees status and charger, not setup or users', async () => {
    fakeServer('Anna');
    open('/');
    expect((await screen.findByRole('link', { name: /Status/ })).getAttribute('href')).toBe('/status');
    expect(screen.getByRole('link', { name: /Charger/ }).getAttribute('href')).toBe('/ocpp-ui');
    expect(screen.queryByRole('link', { name: /Configuration/ })).toBeNull();
    expect(screen.queryByRole('link', { name: 'Users' })).toBeNull();
  });

  test('an admin also sees configuration and users', async () => {
    fakeServer('Koen');
    open('/');
    expect((await screen.findByRole('link', { name: /Configuration/ })).getAttribute('href')).toBe('/config-ui');
    expect(screen.getByRole('link', { name: 'Users' })).toBeTruthy();
  });

  test('a normal user opening the users page by hand is sent home', async () => {
    const server = fakeServer('Anna');
    open('/users');
    expect(await screen.findByRole('link', { name: /Status/ })).toBeTruthy();
    expect(server.count('GET /api/users')).toBe(0);
  });
});

describe('language', () => {
  test('follows a Dutch browser', async () => {
    language('nl-BE');
    fakeServer();
    open('/');
    expect(await screen.findByRole('button', { name: 'Aanmelden' })).toBeTruthy();
    expect(document.documentElement.lang).toBe('nl');
  });

  test('falls back to English', async () => {
    language('fr-BE');
    fakeServer();
    open('/');
    expect(await screen.findByRole('button', { name: 'Sign in' })).toBeTruthy();
  });
});
