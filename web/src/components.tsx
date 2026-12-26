import { Alert, Button, Dialog, DialogActions, DialogContent, DialogContentText, DialogTitle, InputAdornment, Stack, TextField } from '@mui/material';
import { useState, type FormEvent, type ReactNode } from 'react';
import { errorText, texts } from './i18n';
import { useAction } from './session';
import type { ErrorCode } from './wire';

type PasswordFieldProps = { label: string; value: string; onChange: (value: string) => void; isNew?: boolean; autoFocus?: boolean };

export function PasswordField({ label, value, onChange, isNew = false, autoFocus }: PasswordFieldProps) {
  const t = texts();
  const [visible, setVisible] = useState(false);
  return (
    <TextField
      label={label}
      type={visible ? 'text' : 'password'}
      value={value}
      onChange={(e) => onChange(e.target.value)}
      helperText={isNew ? t.passwordHint : undefined}
      autoComplete={isNew ? 'new-password' : 'current-password'}
      autoFocus={autoFocus}
      required
      fullWidth
      slotProps={{
        input: {
          endAdornment: (
            <InputAdornment position="end">
              <Button size="small" onClick={() => setVisible(!visible)}>{visible ? t.hide : t.show}</Button>
            </InputAdornment>
          ),
        },
      }}
    />
  );
}

export function ErrorAlert({ code }: { code?: ErrorCode }) {
  return code ? <Alert severity="error">{errorText(code)}</Alert> : null;
}

type FormDialogProps = {
  title: string;
  text?: string;
  submitLabel: string;
  danger?: boolean;
  onSubmit: () => Promise<void>;
  onClose: () => void;
  children?: ReactNode;
};

/** A dialog around one request: stays open with an explanation when it fails, closes when it succeeds. */
export function FormDialog({ title, text, submitLabel, danger, onSubmit, onClose, children }: FormDialogProps) {
  const t = texts();
  const { busy, error, run } = useAction();
  const submit = (e: FormEvent) => {
    e.preventDefault();
    void run(async () => {
      await onSubmit();
      onClose();
    });
  };
  return (
    <Dialog open onClose={busy ? undefined : onClose} fullWidth maxWidth="xs">
      <form onSubmit={submit} noValidate>
        <DialogTitle>{title}</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ pt: 1 }}>
            {text && <DialogContentText>{text}</DialogContentText>}
            {children}
            <ErrorAlert code={error} />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose} disabled={busy}>{t.cancel}</Button>
          <Button type="submit" variant="contained" color={danger ? 'error' : 'primary'} disabled={busy}>{submitLabel}</Button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
