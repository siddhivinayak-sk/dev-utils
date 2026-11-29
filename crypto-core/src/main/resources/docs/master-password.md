# Master Password

## Purpose
Guard the local secret vault with a master password. The vault stores keys and other secrets encrypted, and the master password unlocks them for the session.

## Inputs
- When setting up, a new master password and its confirmation.
- When unlocking, the existing master password.

## Outputs
- An unlocked vault for the current session, or a rejection on a wrong password.
- A confirmation when a new master password is set.

## Steps
1. On first use, choose a strong master password and confirm it.
2. On later starts, enter the master password to unlock the vault.
3. Work with stored secrets while the vault is unlocked.
4. Lock the vault or close the app to secure the secrets again.

## Security warnings
- The master password is not recoverable; if it is lost, the encrypted secrets cannot be read.
- Choose a long, unique passphrase, because it protects every stored secret.
