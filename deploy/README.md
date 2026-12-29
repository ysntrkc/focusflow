# Server operations

`server-bootstrap.sh` prepares the server once and `deploy.sh` ships a release (GitHub Actions runs
it after CI passes on `main`). This page covers the database backups.

## Backups

Every deploy dumps the database to `/opt/focusflow/backups/focusflow-<release>.dump` **before** it
switches to `<release>`, and checks that the dump is readable. The 14 newest dumps are kept. They are
the only automatic backups and they stay on the server.

To take one by hand, on the server:

```sh
sudo -u postgres pg_dump -Fc focusflow | sudo tee "/opt/focusflow/backups/focusflow-$(date -u +%Y%m%dT%H%M%SZ)-manual.dump" > /dev/null
```

To copy the newest dump off the server, run this on your own machine. The file holds personal data
and password hashes, so keep it private.

```sh
scp "ubuntu-server:$(ssh ubuntu-server 'ls -1t /opt/focusflow/backups/*.dump | head -1')" .
```

## Restore

Everything written after the dump is lost, and people may have to sign in again. Personal tokens and
assistant connections revoked after the dump work again: revoke them once more in Ayarlar →
Asistanlar.

Do not merge to `main` during a restore, because that starts a deploy. Run the steps on the server,
in one shell.

1. List the dumps, newest first, and choose one. This selects the newest; to use another, set `dump`
   to its path.

   ```sh
   ls -1t /opt/focusflow/backups/*.dump
   dump=$(ls -1t /opt/focusflow/backups/*.dump | head -1)
   ```

2. Restore it into a new database. The live one is not touched, so if this fails nothing has changed;
   run `sudo -u postgres dropdb focusflow_restore` before trying again.

   ```sh
   sudo -u postgres createdb -O focusflow focusflow_restore
   sudo -u postgres pg_restore --exit-on-error -d focusflow_restore < "$dump"
   ```

3. Stop the API, swap the databases and start it again. The old database is kept as
   `focusflow_before_restore`.

   ```sh
   sudo systemctl stop focusflow
   sudo -u postgres psql -v ON_ERROR_STOP=1 -c 'ALTER DATABASE focusflow RENAME TO focusflow_before_restore' -c 'ALTER DATABASE focusflow_restore RENAME TO focusflow'
   sudo systemctl start focusflow
   ```

   The API brings an older schema up to date when it starts.

4. Check that it is up (this waits up to two minutes), then sign in and look at your data.

   ```sh
   curl -fsS --retry 60 --retry-delay 2 --retry-all-errors http://127.0.0.1:8080/api/v1/health
   ```

5. When the data is right, remove the old database. This cannot be undone.

   ```sh
   sudo -u postgres dropdb focusflow_before_restore
   ```

### Going back to an older release

An older release usually starts on a newer database, as long as the newer release only added to the
schema. Then switching `current` back is enough and no data is lost. If it does not start, or the
data itself is damaged, also restore the dump named after the **newer** release (it was taken just
before that release) and switch `current` between stopping and starting the API in step 3.

The five newest releases are kept. This selects the one before the newest; without a database
restore, follow it with `sudo systemctl restart focusflow`.

```sh
cd /opt/focusflow
sudo ln -sfn "$(ls -1dt releases/* | sed -n 2p)" current
```

The web bundle is not kept per release: revert the change on `main` so that the next deploy ships a
matching web app.
