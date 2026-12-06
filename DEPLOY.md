# DEPLOY.md — running the ERP in production on one VPS

For the developer, doing this **the first time**, alone, over SSH. Follow the steps in order; every command is meant to
be copied as is (replace only what is written `LIKE_THIS`). Expect one afternoon for steps 1–5 and one hour for step 6.

What you get at the end:

```
internet --443--> Caddy (HTTPS certificate, the React app, /api/* -> backend)
                    '--> backend (Spring Boot, profile prod) --> PostgreSQL 18 (not reachable from outside)
                                                             '--> Gotenberg (PDF, not reachable from outside)
every night 02:30 (Algiers): pg_dump -> restic (encrypted) -> S3 bucket at another provider
```

Files (all in the repository): `deploy/compose.prod.yaml` (the stack), `deploy/Caddyfile`, `deploy/.env.example` (every
setting, copied to `deploy/.env` on the server), `deploy/postgres-init/10-erp-roles.sh` (database roles, first start
only), `deploy/backup.sh`, `deploy/restore.sh`, `deploy/deploy.sh`, `deploy/systemd/*` (backup timer),
`backend/Dockerfile`, `frontend/Dockerfile`, `.github/workflows/ci.yml`.

> **Never** put a real password, a `.env` file or a backup in git. `deploy/.env`, `deploy/backups/`, `deploy/restore/`
> and `deploy/logs/` are in `.gitignore`.

---

## 1. Rent a VPS and buy a domain

1. **VPS**: Hetzner Cloud (e.g. CPX31 / CX42 class) or OVHcloud VPS, **4 vCPU / 8 GB RAM / ≥ 80 GB disk**, image
   **Ubuntu 24.04 LTS**, a datacenter in the EU (Falkenstein / Nuremberg / Helsinki, Gravelines / Strasbourg).
   - When the provider asks for an **SSH key**, give your public key (on Windows, PowerShell:
     `ssh-keygen -t ed25519 -C "erp-vps"` then `Get-Content $env:USERPROFILE\.ssh\id_ed25519.pub`). Keep the private key
     (`id_ed25519`) only on your PC, protected by a passphrase.
   - Write down the server's **IPv4 address** (below: `SERVER_IP`).
   - Enable the provider's **automatic snapshots / backups** if offered (cheap, a second safety net; our own backups
     in step 6 remain the real ones).
2. **Domain**: buy one (e.g. at OVH, Gandi, Namecheap; a `.dz` domain goes through an accredited Algerian registrar).
   Below: `erp.example.dz` = the name the clients will type (`ERP_DOMAIN`).
3. **DNS**: in the registrar's DNS zone, create an **A record** `erp` (or `@` for the bare domain) → `SERVER_IP`,
   TTL 300. Check from your PC, after a few minutes: `nslookup erp.example.dz` must answer `SERVER_IP`.
   (No AAAA / IPv6 record unless you know the VPS's IPv6 works.)

## 2. Secure the server

From your PC: `ssh root@SERVER_IP` (first login, with your key). Then, on the server:

```bash
# system up to date
apt update && apt full-upgrade -y

# a normal user "erp" with sudo, and your SSH key copied to it
adduser --disabled-password --gecos "" erp
usermod -aG sudo erp
mkdir -p /home/erp/.ssh && cp /root/.ssh/authorized_keys /home/erp/.ssh/
chown -R erp:erp /home/erp/.ssh && chmod 700 /home/erp/.ssh && chmod 600 /home/erp/.ssh/authorized_keys
passwd erp            # a password for sudo only (SSH will refuse passwords); store it in your password manager
```

**Keep this root session open** and test from a second PowerShell window: `ssh erp@SERVER_IP` then `sudo whoami`
(→ `root`). Only when that works, back in the server:

```bash
# SSH: keys only, no root login
cat > /etc/ssh/sshd_config.d/10-erp-hardening.conf <<'EOF'
PermitRootLogin no
PasswordAuthentication no
KbdInteractiveAuthentication no
PubkeyAuthentication yes
EOF
sshd -t && systemctl restart ssh

# firewall: only SSH, HTTP (certificate + redirect) and HTTPS
ufw default deny incoming
ufw default allow outgoing
ufw allow 22/tcp
ufw allow 80/tcp
ufw allow 443/tcp
ufw allow 443/udp
ufw --force enable
ufw status verbose

# security updates installed automatically (reboot at 04:00 Algiers if a kernel update needs it)
apt install -y unattended-upgrades
dpkg-reconfigure -f noninteractive unattended-upgrades
cat > /etc/apt/apt.conf.d/52erp-reboot <<'EOF'
Unattended-Upgrade::Automatic-Reboot "true";
Unattended-Upgrade::Automatic-Reboot-Time "04:00";
EOF

# fail2ban: bans an IP after repeated failed SSH logins
apt install -y fail2ban
cat > /etc/fail2ban/jail.d/sshd.local <<'EOF'
[sshd]
enabled = true
maxretry = 5
bantime = 1h
EOF
systemctl enable --now fail2ban
fail2ban-client status sshd

# server clock in Algiers time (logs, cron); the containers set TZ=Africa/Algiers themselves
timedatectl set-timezone Africa/Algiers
timedatectl
```

Log out of root (`exit`) and from now on always use `ssh erp@SERVER_IP`.

> **Docker and ufw**: ports published by Docker (here only 80 and 443, by Caddy) bypass ufw's rules. That is why
> `compose.prod.yaml` publishes nothing else: PostgreSQL, Gotenberg and the backend have **no** `ports:` at all.

## 3. Install Docker and put the code on the server

```bash
# Docker Engine + Compose plugin from Docker's official repository (not the Ubuntu "docker.io" package)
sudo apt install -y ca-certificates curl git
sudo install -m 0755 -d /etc/apt/keyrings
sudo curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
sudo chmod a+r /etc/apt/keyrings/docker.asc
echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu $(. /etc/os-release && echo "$VERSION_CODENAME") stable" | sudo tee /etc/apt/sources.list.d/docker.list > /dev/null
sudo apt update
sudo apt install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
sudo usermod -aG docker erp
exit                          # log out and in again so the "docker" group applies
```

`ssh erp@SERVER_IP` again, then `docker run --rm hello-world` must print "Hello from Docker!".

**The code** — a PRIVATE GitHub repository, read by the server with a read-only deploy key:

1. On your PC (once): create a **private** repository on github.com (e.g. `erp`, no README), then in `D:\CODE\erp`:
   ```powershell
   git remote add origin git@github.com:YOUR_GITHUB_USER/erp.git
   git push -u origin main
   ```
   The CI (`.github/workflows/ci.yml`) now runs on every push: Actions tab, it must be green.
2. On the server, a key that can only READ this repository:
   ```bash
   ssh-keygen -t ed25519 -N "" -C "erp-vps-deploy" -f ~/.ssh/github_deploy
   cat ~/.ssh/github_deploy.pub
   cat >> ~/.ssh/config <<'EOF'
   Host github.com
       IdentityFile ~/.ssh/github_deploy
       IdentitiesOnly yes
   EOF
   ```
   GitHub → the repository → Settings → Deploy keys → Add deploy key: title `erp-vps`, paste the `.pub` line,
   **leave "Allow write access" unticked**.
3. Clone:
   ```bash
   cd ~ && git clone git@github.com:YOUR_GITHUB_USER/erp.git erp
   cd ~/erp/deploy && ls
   ```
   (The folder MUST be `/home/erp/erp`: the systemd files of step 6 use that path.)

## 4. Settings, first start, HTTPS check

```bash
cd ~/erp/deploy
cp .env.example .env
chmod 600 .env
# one strong password per line to paste into .env (run it 4 times: superuser, owner, app, restic):
openssl rand -hex 32
nano .env                     # fill EVERY value: ERP_DOMAIN, ACME_EMAIL, the 3 database passwords, (restic: step 6)
```

Put a copy of the whole `.env` in your password manager now.

First start (builds the two images: 5–10 minutes the first time):

```bash
./deploy.sh
```

What happens: `git pull`, no backup yet (no database), images `erp-backend:<commit>` / `erp-web:<commit>` built, the
stack started. PostgreSQL creates its cluster and runs `postgres-init/10-erp-roles.sh` (roles `erp_owner`,
`erp_backup`, database `erp`), the backend starts with the profile **prod**, Flyway migrates as `erp_owner` (V1 → latest)
and sets `erp_app`'s password, Caddy asks Let's Encrypt for the certificate. `deploy.sh` waits until the backend is
healthy and prints `docker compose ps` (5 services `Up`, backend `healthy`).

If the backend stops at once with **APPLICATION FAILED TO START** and a list of `ERP_...` variables, a value of `.env`
is missing or still a dev value: fix it, run `./deploy.sh --skip-backup` again.

Checks, from **your PC**:

```powershell
curl.exe -sS https://erp.example.dz/api/health          # {"status":"UP"}
curl.exe -sS -o NUL -w "%{http_code}\n" https://erp.example.dz/actuator/health   # 404 (not public)
curl.exe -sSI http://erp.example.dz                       # 308 redirect to https://
```

and open `https://erp.example.dz` in the browser: the login page, with a valid padlock.
On the server, `docker compose -f compose.prod.yaml logs caddy | grep -i certificate` shows "certificate obtained".

## 5. The first tenant (client) and the first login

The onboarding command runs in a throw-away container of the backend image (same database settings as the backend):

```bash
cd ~/erp/deploy
docker compose -f compose.prod.yaml run --rm backend onboard-tenant \
  --name "NOM DU CLIENT" --company "RAISON SOCIALE SARL" \
  --owner-name "Prénom Nom" --owner-phone 05XXXXXXXX --owner-email client@example.dz \
  --subscription-until 2027-12-31 --max-users 5 --max-depots 2
```

It prints the owner's **password ONCE**: give it to the client (in person / by phone, not by e-mail). At the first
login the ERP asks for a new password. Other commands (CLAUDE.md section 3):

```bash
docker compose -f compose.prod.yaml run --rm backend list-tenants
docker compose -f compose.prod.yaml run --rm backend update-tenant --tenant-id 10 --subscription-until 2028-12-31
docker compose -f compose.prod.yaml run --rm backend update-tenant --tenant-id 10 --status SUSPENDED
```

Log in at `https://erp.example.dz` with the phone + password, choose the new password, check Paramètres > Société.

## 6. Backups

**a) The bucket** — at a provider **other than the VPS's** (if the VPS provider has a problem, the backups survive),
S3-compatible: Backblaze B2 (10 GB free), Scaleway Object Storage, OVH Object Storage, Wasabi...

1. Create a **private** bucket, e.g. `erp-backups-<random>` (a region in the EU).
2. Create an **application key restricted to this bucket** (read + write), write down its key id and secret.
3. The repository URL, for `.env` `RESTIC_REPOSITORY`: `s3:https://<the provider's S3 endpoint>/<bucket>` — e.g.
   B2 `s3:https://s3.eu-central-003.backblazeb2.com/erp-backups-xyz` (the endpoint is shown on the bucket page),
   Scaleway `s3:https://s3.fr-par.scw.cloud/erp-backups-xyz` (+ `RESTIC_S3_REGION=fr-par`).

**b) .env** — fill `RESTIC_REPOSITORY`, `RESTIC_PASSWORD` (`openssl rand -hex 32`), `RESTIC_S3_ACCESS_KEY_ID`,
`RESTIC_S3_SECRET_ACCESS_KEY` (`RESTIC_S3_REGION` if needed). **Save `RESTIC_PASSWORD` in your password manager: the
backups are encrypted with it; without it nobody — you included — can ever read them.**

**c) Initialise the repository and back up by hand**

```bash
cd ~/erp/deploy
docker compose -f compose.prod.yaml run --rm restic init        # once: "created restic repository ..."
./backup.sh                                                     # ends with "backup OK in N s"
docker compose -f compose.prod.yaml run --rm restic snapshots   # one snapshot, tag erp-db
```

**d) Restore test** (into a throw-away database, the real one is not touched):

```bash
./restore.sh
```

It downloads the latest snapshot, restores it into `erp_restore_check`, prints the schema version and counts (tenants,
users, products, customers, validated sales, last sale, last audit row) and drops the throw-away database. The numbers
must look like your real data.

**e) Every night at 02:30 (Algiers)**

```bash
sudo cp systemd/erp-backup.service systemd/erp-backup.timer /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now erp-backup.timer
systemctl list-timers erp-backup.timer        # NEXT = tonight 02:30
```

The next morning: `tail -20 logs/backup.log` (or `journalctl -u erp-backup --since yesterday`) ends with
`backup OK`. Retention: 7 daily + 4 weekly + 12 monthly snapshots (older ones are pruned); `restic check` every Sunday.

**f) The monthly restore test** — a backup is only a backup if it restores. On the **1st of every month**:
`cd ~/erp/deploy && ./restore.sh` and compare the counts with the screens. To do it automatically (result in
`logs/restore.log` / `journalctl -u erp-restore-check`):

```bash
sudo cp systemd/erp-restore-check.service systemd/erp-restore-check.timer /etc/systemd/system/
sudo systemctl daemon-reload && sudo systemctl enable --now erp-restore-check.timer
```

Still look at the log every month. Twice a year, also restore on another machine (your PC) to be sure you can do it
without the server: install restic, set the same `RESTIC_*` variables, `restic snapshots`, `restic restore latest`.

**Replacing the real database by a backup** (disaster, or a bad migration) — `restore.sh --force` keeps the current
database under another name, so nothing is lost:

```bash
docker compose -f compose.prod.yaml run --rm restic snapshots      # choose the ID (e.g. the "pre-deploy" one)
./restore.sh --snapshot SNAPSHOT_ID --force
```

## 7. Monitoring

1. **Uptime monitor** (free): UptimeRobot (uptimerobot.com) or Better Stack (betterstack.com/uptime).
   New HTTP(s) monitor: URL `https://erp.example.dz/api/health`, every 5 minutes, keyword `"UP"` (or "status 200"),
   alerts by **e-mail + the mobile app** (push) to you. Also turn on its SSL-expiry alert (Caddy renews automatically;
   the alert tells you if it ever doesn't). `/api/health` answers 200 `{"status":"UP"}` when the application and its
   database work, 503 `{"status":"DOWN"}` otherwise; it shows nothing else.
2. **Logs** (`cd ~/erp/deploy`):
   ```bash
   docker compose -f compose.prod.yaml ps                       # everything Up, backend healthy
   docker compose -f compose.prod.yaml logs --tail 200 backend  # last lines of the application
   docker compose -f compose.prod.yaml logs -f --since 10m backend caddy   # follow (Ctrl+C to stop)
   docker compose -f compose.prod.yaml logs backend | grep -E "ERROR|WARN" | tail -50
   tail -50 logs/backup.log logs/deploy.log
   ```
   Docker keeps at most 5 × 10 MB of logs per container (older lines are deleted automatically). Passwords, session
   ids and request bodies are never logged.

   **A user gives you an error reference** (the message says e.g. "Réf. : K7Q2M9XA4TZB"; every response also carries
   it in the `X-Request-Id` header):
   ```bash
   docker compose -f compose.prod.yaml logs backend | grep K7Q2M9XA4TZB
   ```
   The backend writes one JSON object per line (ECS format). Useful fields: `requestId` (the reference: every line
   of that request has it), `tenantId` / `userId` / `companyId` (who, as ids; look them up with `list-tenants` or in
   the database), `log.level` (`ERROR` = a bug: the `error.stack_trace` field says where), `message` (e.g.
   `POST /api/sales/documents/12/validate 500 85ms`, or a business line `event=document_validated type=INVOICE
   id=12 number=...`), `@timestamp` (UTC).
3. **Disk space** (the database, the images and the local dump live on the VPS disk):
   ```bash
   df -h /                        # keep "Use%" under 80 %
   docker system df               # images / volumes
   docker image prune -a --filter "until=720h"   # removes images unused for 30 days (keeps the running ones)
   ```
   Look once a week, or add a disk monitor in Better Stack if you take its agent.

## 8. Updating the application, rolling back

**Update** (after the change is merged on `main`, pushed, and the CI is green):

```bash
cd ~/erp/deploy && ./deploy.sh
```

It does: `git pull --ff-only`, a backup tagged **pre-deploy** (stops if it fails), builds `erp-backend:<commit>` and
`erp-web:<commit>`, `docker compose up -d` (a few seconds of downtime while the backend restarts; **Flyway applies the
new migrations at that start**), waits until healthy, checks `/api/health`, shows the status, writes `logs/deploy.log`.

**Rolling back** — the images of the previous deploys stay on the server (`docker images | grep erp-`):

```bash
tail -5 logs/deploy.log                       # "deploy OK: <new> (previous: <old>; to go back: ...)"
./deploy.sh --rollback OLD_COMMIT
```

That is enough when the new version added **no migration** (or a migration the old code ignores, e.g. a new column).
If a migration went wrong or the old code can't work with the new schema: put the database back as it was before the
deploy, then start the old version:

```bash
docker compose -f compose.prod.yaml run --rm restic snapshots --tag pre-deploy   # the latest one = before the deploy
./restore.sh --snapshot SNAPSHOT_ID --force
./deploy.sh --rollback OLD_COMMIT
```

Everything typed in the ERP between the deploy and the restore is lost: tell the clients, roll back quickly.
Then fix the migration in a NEW migration file (never edit an applied one: CLAUDE.md section 4).

## 9. Before the FIRST REAL CLIENT — checklist

- [ ] **Accountant checklist** of BLUEPRINT.md: every line answered by the expert-comptable, rules changed where needed.
- [ ] **Arabic review** of BLUEPRINT.md done by a native speaker (screens, legal mentions, printed labels, amount in
      words).
- [ ] **Legal status** of your activity (auto-entrepreneur / company), contract and invoice for the subscription.
- [ ] **Law 18-07 / ANPDP** (protection of personal data): real client data (customers' names, phones, NIF...) on an EU
      server is a transfer of personal data out of Algeria. **Get legal advice** (declaration / authorisation with the
      ANPDP, or move to an **Algerian host** — BLUEPRINT "Hosting": Algerian host for production before the first
      paying client). This deployment is first for demo / test / pilot.
- [ ] **Backups** running every night for at least a week, **one restore test done** (`./restore.sh`), the restic
      password and `.env` saved outside the server.
- [ ] **Uptime monitor** active and an alert received once (stop the backend 6 minutes:
      `docker compose -f compose.prod.yaml stop backend`, then `start backend`).
- [ ] **Demo data removed**: no demo / test tenant left active (`list-tenants`; `update-tenant --tenant-id N
      --status SUSPENDED` for the test ones), the client's own tenant created with `onboard-tenant`.
- [ ] Your own access: the deploy key is read-only, SSH by key only, the `erp` user's sudo password saved.

---

## Appendix A — security headers and Content-Security-Policy (deploy/Caddyfile)

Every answer: `Strict-Transport-Security` (HTTPS only for a year), `X-Content-Type-Options: nosniff`,
`Referrer-Policy: strict-origin-when-cross-origin`, `X-Frame-Options: DENY`, `Permissions-Policy` (no camera, micro,
location, payment, USB), no `Server` header. Request bodies are limited to 11 MB (= the backend's limit for an import:
a 10 MB file + the form around it).

The React app gets this CSP: `default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline';
img-src 'self' data: blob:; font-src 'self' data:; connect-src 'self'; frame-src 'self' blob:; worker-src 'self' blob:;
object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'; upgrade-insecure-requests`.

- **scripts: only our own files** — the Vite build has no inline script, so no `'unsafe-inline'` / `'unsafe-eval'` for
  scripts: an injected `<script>` would not run.
- **styles: `'unsafe-inline'`** — Ant Design (CSS-in-JS) creates `<style>` elements in the page at run time, and its
  components use inline `style` attributes. A nonce would need a server that rewrites index.html at each request; for
  styles the risk is small (CSS can't run code).
- **images: `data:` and `blob:`** — antd's icons / placeholders and image previews; the company logo comes from `/api`
  (same origin).
- `/api/*` answers only get `frame-ancestors 'none'` (a CSP for JSON is useless, and a strict one can break the
  browser's PDF viewer for the printed documents).

## Appendix B — testing the production stack on your PC

`deploy/compose.local.yaml` changes only three things: its own project name `erp-local` (never mixed with the dev
stack `erp` of `compose.yaml` nor a production stack `erp-prod`: their containers and their `pgdata` volumes stay
untouched), Caddy takes its certificate from its own local authority (`ERP_TLS=internal` → `tls internal` instead of
Let's Encrypt) and restic writes to a local Docker volume instead of S3. Ports 80 and 443 of the PC must be free.

1. `deploy/.env.local` (git-ignored), like `.env.example` but: `ERP_DOMAIN=localhost`, `ACME_EMAIL=dev@example.com`,
   `RESTIC_REPOSITORY=/restic-repo`, the S3 keys empty, `ERP_IMAGE_TAG=local`, test passwords (`openssl rand -hex 32`).
2. Build and start (PowerShell, in `D:\CODE\erp\deploy`):
   ```powershell
   docker compose -f compose.prod.yaml -f compose.local.yaml --env-file .env.local up -d --build
   docker compose -f compose.prod.yaml -f compose.local.yaml --env-file .env.local ps     # backend "healthy"
   curl.exe -k https://localhost/api/health                                                # {"status":"UP"}
   docker compose -f compose.prod.yaml -f compose.local.yaml --env-file .env.local run --rm backend onboard-tenant --name "Test" --company "Test SARL" --owner-name "Patron" --owner-phone 0550250025 --subscription-until 2027-12-31
   ```
   Open `https://localhost`: the browser warns about the certificate (Caddy's local authority is not trusted by
   Windows): continue anyway for the test.
3. The scripts, in **Git Bash** (same folder). Three variables make them use the local files; `MSYS_NO_PATHCONV=1`
   stops Git Bash from rewriting the container paths (`/backups/...`) into Windows paths:
   ```bash
   export MSYS_NO_PATHCONV=1 ERP_ENV_FILE=.env.local ERP_COMPOSE_OVERRIDE=compose.local.yaml ERP_CURL_INSECURE=1
   docker compose -f compose.prod.yaml -f compose.local.yaml --env-file .env.local run --rm -T restic init
   ./backup.sh
   ./restore.sh                                   # check into a throw-away database
   ./restore.sh --snapshot SNAPSHOT_ID --force    # replace the database (the previous one is kept)
   ./deploy.sh --rollback local                   # restart on the "local" images, wait for health
   ```
   (On Windows the scripts' own log lines show UTC: Git Bash does not know the zone name; on Ubuntu they show Algiers
   time.) The login limit counts per IP: after 10 wrong passwords from your PC, wait 5 minutes or restart the backend.
4. Stop and delete everything of the test (containers, networks, volumes, the local restic repository):
   ```powershell
   docker compose -f compose.prod.yaml -f compose.local.yaml --env-file .env.local --profile tools down -v
   Remove-Item -Recurse backups, restore, logs, .env.local
   ```
