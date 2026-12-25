import { cleanup, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, vi } from 'vitest';
import { App } from '../App';

export const language = (value: string) => vi.spyOn(navigator, 'language', 'get').mockReturnValue(value);

export function open(path: string) {
  window.history.replaceState(null, '', path);
  render(<App />);
  return userEvent.setup();
}

export const row = async (name: string) => (await screen.findByText(name)).closest('li')!;

beforeEach(() => { language('en-GB'); });
afterEach(cleanup);
