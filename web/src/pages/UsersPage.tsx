import { Button, List, ListItem, ListItemText, MenuItem, Paper, Stack, TextField, Typography } from '@mui/material';
import { useEffect, useState } from 'react';
import { api, ApiError, type User } from '../api';
import { ErrorAlert, FormDialog, PasswordField } from '../components';
import { texts } from '../i18n';
import { useAction, useSession } from '../session';
import { oneOf, roles, type Role } from '../wire';

type OpenDialog = { kind: 'add' } | { kind: 'password' | 'remove'; user: User };

export function UsersPage() {
  const t = texts();
  const { me } = useSession();
  const { error, run } = useAction();
  const [users, setUsers] = useState<User[]>([]);
  const [dialog, setDialog] = useState<OpenDialog>();
  const close = () => setDialog(undefined);

  const refresh = () => void run(async () => setUsers(await api.users()));
  useEffect(refresh, []);

  return (
    <Stack spacing={2}>
      <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'center' }}>
        <Typography variant="h5" component="h1">{t.users}</Typography>
        <Button variant="contained" onClick={() => setDialog({ kind: 'add' })}>{t.addUser}</Button>
      </Stack>
      <ErrorAlert code={error} />
      <Paper variant="outlined">
        <List disablePadding>
          {users.map((user) => (
            <ListItem key={user.id} divider sx={{ flexWrap: 'wrap', gap: 1 }}>
              <ListItemText primary={user.username} secondary={t[user.role] + (user.id === me.id ? ` (${t.you})` : '')} />
              <Button size="small" onClick={() => setDialog({ kind: 'password', user })}>{t.setPassword}</Button>
              {user.id !== me.id && (
                <Button size="small" color="error" onClick={() => setDialog({ kind: 'remove', user })}>{t.remove}</Button>
              )}
            </ListItem>
          ))}
        </List>
      </Paper>
      {dialog?.kind === 'add' && <AddDialog onClose={close} onDone={refresh} />}
      {dialog?.kind === 'password' && <SetPasswordDialog user={dialog.user} onClose={close} />}
      {dialog?.kind === 'remove' && <RemoveDialog user={dialog.user} onClose={close} onDone={refresh} />}
    </Stack>
  );
}

type DialogProps = { onClose: () => void; onDone: () => void };

function AddDialog({ onClose, onDone }: DialogProps) {
  const t = texts();
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [role, setRole] = useState<Role>('user');
  const submit = async () => {
    await api.addUser(username, password, role);
    onDone();
  };
  return (
    <FormDialog title={t.addUser} submitLabel={t.add} onSubmit={submit} onClose={onClose}>
      <TextField label={t.username} value={username} onChange={(e) => setUsername(e.target.value)} autoComplete="off" autoFocus required fullWidth />
      <PasswordField label={t.password} value={password} onChange={setPassword} isNew />
      <TextField label={t.role} value={role} onChange={(e) => setRole(oneOf(roles, e.target.value) ?? role)} select fullWidth>
        <MenuItem value="user">{t.user}</MenuItem>
        <MenuItem value="admin">{t.admin}</MenuItem>
      </TextField>
    </FormDialog>
  );
}

function SetPasswordDialog({ user, onClose }: { user: User; onClose: () => void }) {
  const t = texts();
  const [password, setPassword] = useState('');
  return (
    <FormDialog title={t.setPasswordTitle(user.username)} text={t.setPasswordText} submitLabel={t.save}
      onSubmit={() => api.setPassword(user.id, password)} onClose={onClose}>
      <PasswordField label={t.newPassword} value={password} onChange={setPassword} isNew autoFocus />
    </FormDialog>
  );
}

function RemoveDialog({ user, onClose, onDone }: DialogProps & { user: User }) {
  const t = texts();
  const submit = async () => {
    try {
      await api.removeUser(user.id);
    } catch (e) {
      // Already removed, for example from another tab: that is what was asked for.
      if (!(e instanceof ApiError && e.code === 'user_not_found')) throw e;
    }
    onDone();
  };
  return (
    <FormDialog title={t.removeTitle(user.username)} text={t.removeText(user.username)} submitLabel={t.remove} danger
      onSubmit={submit} onClose={onClose} />
  );
}
