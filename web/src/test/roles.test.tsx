import { screen } from '@testing-library/react';
import { describe, expect, test } from 'vitest';
import { fakeServer } from './fakeServer';
import { language, open } from './helpers';

describe('what each role sees', () => {
  test('a normal user sees Home and their account, not setup or users', async () => {
    fakeServer('Anna');
    open('/');
    await screen.findByRole('list', { name: 'Energy' });
    expect(screen.getAllByRole('link').map((link) => link.getAttribute('href'))).toEqual(['/', '/energy', '/dashboards', '/account']);
  });

  test('an admin also sees charger setup, users and configuration', async () => {
    fakeServer('Koen');
    open('/');
    await screen.findByRole('list', { name: 'Energy' });
    expect(screen.getAllByRole('link').map((link) => link.getAttribute('href'))).toEqual(['/', '/energy', '/dashboards', '/charger', '/users', '/configuration', '/logs', '/account']);
  });

  test('a normal user opening the configuration by hand is sent home', async () => {
    const server = fakeServer('Anna');
    open('/configuration');
    expect(await screen.findByRole('list', { name: 'Energy' })).toBeTruthy();
    expect(server.calls.filter((call) => call.includes('/api/config'))).toEqual([]);
  });

  test('a normal user opening the log by hand is sent home', async () => {
    const server = fakeServer('Anna');
    open('/logs');
    expect(await screen.findByRole('list', { name: 'Energy' })).toBeTruthy();
    expect(server.calls.filter((call) => call.includes('/api/logs'))).toEqual([]);
  });

  test('a normal user opening the users page by hand is sent home', async () => {
    const server = fakeServer('Anna');
    open('/users');
    expect(await screen.findByRole('list', { name: 'Energy' })).toBeTruthy();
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
