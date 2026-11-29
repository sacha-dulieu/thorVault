# Docker deployment

Run these commands from the ThorVault repository root (the directory containing `docker-compose.yml`):

```bash
cp .env.example .env
openssl rand -hex 32
```

Put the generated random value into `THORVAULT_TOKEN` in `.env`. Keep that token private and enter the exact same value in ThorVault Settings on the AYN Thor. The token is not one of the Android signing secrets; it authenticates requests to your self-hosted backup server.

Start or update the server without deleting its persistent data volume:

```bash
docker compose config --quiet
docker compose up -d --build
docker compose ps
docker compose logs --tail=100 thorvault
```

The container publishes port `8770` on the host by default and listens on `8765` inside Docker. Configure the client URL as `http://SERVER-IP:8770` (or your HTTPS reverse-proxy URL).

Persistent SQLite data, snapshots, import backups and generated saves are stored in the named Docker volume `thorvault-data`. Back it up separately. **Do not use `docker compose down -v`** during routine updates; that removes the named data volume.

Optional ROM/save catalogue access requires bind mounts in `docker-compose.yml` and host paths mounted read-only at `/data/roms` and `/data/saves`. The catalogue is separate from the Vault snapshot database.

The `/api/health` endpoint is public for version/health discovery. Backup, client-registration and save endpoints require the `X-ThorVault-Token` header. A `401 Unauthorized` means the token supplied by the app does not exactly match the `THORVAULT_TOKEN` value loaded by the running container; changing `.env` requires recreating the container with `docker compose up -d`.
