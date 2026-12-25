import { screen, waitFor, within } from '@testing-library/react';
import type userEvent from '@testing-library/user-event';
import { describe, expect, test } from 'vitest';
import { fakeServer } from './fakeServer';
import { open, row } from './helpers';

describe('managing users', () => {
  async function openAddDialog(user: ReturnType<typeof userEvent.setup>) {
    await user.click(await screen.findByRole('button', { name: 'Add user' }));
    return within(await screen.findByRole('dialog'));
  }

  test('adds a user as a normal user by default, once, even on a double click', async () => {
    const server = fakeServer('Koen');
    const user = open('/users');
    const dialog = await openAddDialog(user);
    await user.type(dialog.getByLabelText(/Username/), 'Tom');
    await user.type(dialog.getByLabelText(/^Password/), 'password3');
    await user.dblClick(dialog.getByRole('button', { name: 'Add' }));
    await row('Tom');
    expect(server.accounts.at(-1)).toMatchObject({ username: 'Tom', role: 'user', password: 'password3' });
    expect(server.count('POST /api/users')).toBe(1);
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  });

  test('a list that fails to reload is not reported as a failed add', async () => {
    const server = fakeServer('Koen');
    const user = open('/users');
    const dialog = await openAddDialog(user);
    await user.type(dialog.getByLabelText(/Username/), 'Tom');
    await user.type(dialog.getByLabelText(/^Password/), 'password3');
    server.offlineAfter('POST /api/users');
    await user.click(dialog.getByRole('button', { name: 'Add' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(server.names()).toContain('Tom');
    expect((await screen.findByRole('alert')).textContent).toContain("can't be reached");
  });

  test('explains why a user could not be added and keeps what was typed', async () => {
    fakeServer('Koen');
    const user = open('/users');
    const dialog = await openAddDialog(user);
    await user.type(dialog.getByLabelText(/Username/), 'anna');
    await user.type(dialog.getByLabelText(/^Password/), 'password3');
    await user.click(dialog.getByRole('button', { name: 'Add' }));
    expect((await dialog.findByRole('alert')).textContent).toBe('That username is already in use.');
    expect(dialog.getByLabelText(/Username/)).toHaveProperty('value', 'anna');
  });

  test('removes a user only after confirming by name, once, even on a double click', async () => {
    const server = fakeServer('Koen');
    const user = open('/users');
    await user.click(within(await row('Anna')).getByRole('button', { name: /Remove/ }));
    let dialog = within(await screen.findByRole('dialog'));
    expect(dialog.getByText('Remove Anna?')).toBeTruthy();
    await user.click(dialog.getByRole('button', { name: 'Cancel' }));
    expect(server.names()).toContain('Anna');
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());

    await user.click(within(await row('Anna')).getByRole('button', { name: /Remove/ }));
    dialog = within(await screen.findByRole('dialog'));
    await user.dblClick(dialog.getByRole('button', { name: 'Remove' }));
    await waitFor(() => expect(screen.queryByText('Anna')).toBeNull());
    expect(server.names()).toEqual(['Koen']);
    expect(server.calls.filter((c) => c.startsWith('DELETE'))).toHaveLength(1);
  });

  test('a user someone else already removed simply disappears', async () => {
    const server = fakeServer('Koen');
    const user = open('/users');
    await row('Anna');
    server.accounts.pop();
    await user.click(within(await row('Anna')).getByRole('button', { name: /Remove/ }));
    await user.click(within(await screen.findByRole('dialog')).getByRole('button', { name: 'Remove' }));
    await waitFor(() => expect(screen.queryByText('Anna')).toBeNull());
  });

  test('you cannot remove yourself', async () => {
    fakeServer('Koen');
    open('/users');
    expect(within(await row('Koen')).queryByRole('button', { name: /Remove/ })).toBeNull();
  });

  test('sets another password', async () => {
    const server = fakeServer('Koen');
    const user = open('/users');
    await user.click(within(await row('Anna')).getByRole('button', { name: /Set password/ }));
    const dialog = within(await screen.findByRole('dialog'));
    await user.type(dialog.getByLabelText(/^New password/), 'brand new one');
    await user.click(dialog.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    expect(server.accounts[1].password).toBe('brand new one');
  });
});
