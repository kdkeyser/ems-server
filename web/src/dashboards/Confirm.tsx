import type { ReactNode } from 'react';
import { FormDialogOf } from '../components';
import { useActionOf } from '../session';
import { failureOf } from './api';
import { texts } from './texts';

/** Runs one request at a time, and knows this feature's own failures. */
export const useRequest = () => useActionOf(failureOf);

type Props = { title: string; text?: string; yes: string; no?: string; onYes: () => Promise<void>; onClose: () => void; children?: ReactNode };

/** A question that stays open, with an explanation, when carrying it out fails. */
export const Confirm = ({ yes, no, onYes, ...rest }: Props) => (
  <FormDialogOf {...rest} submitLabel={yes} cancelLabel={no} onSubmit={onYes} codeOf={failureOf} explain={(failure) => texts().failures[failure]} />
);
