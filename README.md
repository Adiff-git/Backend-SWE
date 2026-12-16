# Backend-SWE

## Collaborator setup

This branch includes migrations through V55. Demo setup requires a V55 artifact
approved for the matching helper. The existing demo-v9 release targets V1–V40.
See [the bootstrap maintainer sequence](tools/demo-bootstrap/README.md#maintainer-sequence).
For standalone application configuration, see the [Product Sharing integration guide](docs/product-sharing/frontend-integration.md).

Run the commands below from the repository root, where `compose.dev.yaml` is located.

### 1. Prepare your environment

- Install Git and Docker with Docker Compose v2, and start the local Docker daemon.
- To run the bootstrap script, use Linux Bash or Ubuntu/WSL2. On Windows, enable
  Docker Desktop integration for your WSL distribution and open its terminal.
  On Windows, native PowerShell can also run `scripts/setup-dev.ps1` and
  `scripts/start-dev.ps1`.
- A host Java installation is not required for Docker startup. Java 25 is needed
  only if you run the Maven application/build directly on your computer.

The bootstrap instructions require `scripts/start-dev.sh`, `compose.bootstrap.yaml`
and `tools/demo-bootstrap/` from the maintainer's bootstrap implementation. If your
checkout does not contain these files, obtain that implementation first; this
README alone does not install the tooling. Likewise, Swagger access requires the
Swagger security/configuration changes, not only the existing Springdoc dependency.

### 2. Create `.env.local`

For a **new setup**, copy the example configuration:

```bash
cp .env.example .env.local
```

If `.env.local` already exists, preserve it instead of overwriting your credentials.
Edit it and supply the following private values:

| Variable | What to configure |
|---|---|
| `LOCAL_DB_PASSWORD` | A private password for your local PostgreSQL instance |
| `JWT_SECRET` | A random secret of at least 32 bytes |
| `DEMO_BOOTSTRAP_PASSWORD` | Private password for the 12 customer demo logins, up to 72 UTF-8 bytes |
| `DEMO_BOOTSTRAP_ADMIN_PASSWORD` | Separate private password for `demo_admin` on V55, up to 72 UTF-8 bytes |

Use the following dedicated demo settings. Add any missing entries if your
configuration example predates the bootstrap implementation:

```dotenv
COMPOSE_PROJECT_NAME=backend-swe-demo
LOCAL_DB_NAME=backend_demo
LOCAL_DB_USER=backend
LOCAL_STORAGE_BUCKET=backend-demo-images
DEMO_BOOTSTRAP_ARTIFACT=.private/demo-bootstrap/artifacts/demo-v10
SERVER_PORT=18081
LOCAL_DB_PORT=55433
LOCAL_STORAGE_PORT=14567
LOCAL_STORAGE_SIGNING_ENDPOINT=http://127.0.0.1:14567
LOCAL_MAILPIT_PORT=8025
GOOGLE_ENABLED=false
EMAIL_VERIFICATION_ENABLED=false
```

Keep `.env.local` private. Do not commit passwords, JWT secrets or tokens.
Google login and email verification are optional features and need their own
configuration before enabling them.

### 3. Obtain the private demo inputs

Ask the maintainer for the approved source checkout and frozen artifact through
the team's private sharing channel. They are not supplied by a normal Git clone:

```text
data/Catalog-Data/                         # Source Git checkout, including .git
.private/demo-bootstrap/artifacts/demo-v10/ # Complete approved V55 artifact directory
```

The source checkout must be at commit
`89e3b6c5bc95b533386a349c65305613617d8709`. The artifact must include its
`manifest.json`, `release-approval.json` and all referenced files. Keep source
files/manifests and the frozen artifact unchanged; do not regenerate them during
ordinary setup. Extract private bundles as your normal user and ensure their
files are readable by the helper through your host group.

No AI API key or runtime AI call is needed. Dataset preparation and review are
separate maintainer activities.

### 4. Build the bootstrap helper

```bash
docker build -t backend-swe-demo-bootstrap:local tools/demo-bootstrap
```

This installs the pinned helper dependencies inside its Docker image. You do not
need to install Python packages on your host. Use the implementation that matches
the approved artifact; changing importer code or artifact contents can cause a
compatibility rejection.

### 5. Start the backend and import demo data

```bash
bash scripts/start-dev.sh
```

The script checks configuration and ownership, starts the dedicated infrastructure,
uses the existing backend to apply migrations when needed, imports the approved
dataset, verifies it, and starts the normal backend after successful initialization.
Do not use plain `docker compose up` as a substitute for the full demo import.

The first full business import took approximately 29 minutes in the verified
environment; image checks/uploads and service startup take additional time. Let
the command finish. It must report initialization and backend readiness before
you begin using the API.

The approved dataset contains 1,500 products, 2,257 variants, 500 customers,
178,538 orders and 83,561 reviews. Later normal starts preserve your activity and
skip the business import; asset verification can still take time.

### 6. Open Swagger UI and query the API

| Service | Local address |
|---|---|
| Swagger UI | http://localhost:18081/swagger-ui/index.html |
| OpenAPI JSON | http://localhost:18081/v3/api-docs |
| Public product query | http://localhost:18081/api/products?page=0&size=20 |
| Mailpit | http://localhost:8025 |
| PostgreSQL | `localhost:55433`, database `backend_demo`, user `backend` |

For public catalog requests, open Swagger UI, expand `GET /api/products`, click
**Try it out**, set `page`/`size` if desired, then click **Execute**.

For authenticated requests:

1. Expand `POST /api/auth/login` and click **Try it out**.
2. Enter a demo username and the `DEMO_BOOTSTRAP_PASSWORD` configured in your own
   `.env.local`:

   ```json
   {
     "identifier": "demo_browse",
     "password": "YOUR_PRIVATE_DEMO_PASSWORD"
   }
   ```

3. Click **Execute**. Copy the JWT from the response's **Authorization header**;
   the access token is not returned as an `accessToken` body field.
4. Click **Authorize** at the top of Swagger UI and paste only the token, without
   its `Bearer ` prefix.
5. Try `GET /api/me`, `/api/me/addresses`, `/api/me/cart`, `/api/me/orders` or
   `/api/me/wishlist`.

Example demo usernames include `demo_browse`, `demo_variants`, `demo_cart`,
`demo_checkout`, `demo_stock`, `demo_vouchers`, `demo_orders`, `demo_cancellation`,
`demo_reviews`, `demo_wishlist`, `demo_history` and `demo_behavior`. They share
the locally configured demo password. The other 488 synthetic customers have no
password login. The V55 bootstrap also provisions `demo_admin` with the separately
configured administrator password. Customer APIs return the current user's
records and enforce the existing permissions.

Springdoc 3.1.0 is already included in the project; no additional dependency is
needed. If the UI returns 401/403, confirm you have built and started the backend
version containing the Swagger integration.

### 7. Daily startup, code changes and shutdown

For normal use, run the same command again:

```bash
bash scripts/start-dev.sh
```

After changing Java code, rebuild the backend image before normal startup:

```bash
docker compose --project-name backend-swe-demo --env-file .env.local -f compose.dev.yaml build backend
bash scripts/start-dev.sh
```

To stop the dedicated services while keeping their volumes:

```bash
docker compose --project-name backend-swe-demo --env-file .env.local -f compose.dev.yaml stop
```

Keep the original database/demo password settings for an existing installation.
Changing `.env.local` does not automatically change database credentials or reset
stored demo-login passwords.

## Optional: reset the demo dataset

Use this only when you intentionally want to delete **all records in
`backend_demo`, including your later demo activity**, and import again:

```bash
bash scripts/start-dev.sh --fresh
```

At the prompt, type exactly:

```text
RESET backend_demo
```

Fresh mode recreates only the dedicated database and cleans importer-owned
objects/checkpoints. It retains the PostgreSQL volume and non-owned uploaded
objects/checkpoints. It does not provide an automatic backup or undo. Do not use
`docker compose down -v` or broad Docker pruning as a replacement.

## Troubleshooting and verification

- **Missing source/artifact:** obtain the complete approved private bundle from
  the maintainer; do not edit checksums or invent an approval record.
- **Compatibility or ownership rejection:** preserve the existing data and use
  matching tooling/configuration. See the recovery guide before attempting a reset.
- **Lock already held:** let the active invocation finish. Do not remove a lock
  merely because it looks old; recovery requires proving its workers have stopped.
- **Port conflict:** check ports `18081`, `55433`, `14567` and `8025`. Do not stop
  unrelated projects or change an existing database's identity to work around it.
- **Login fails after editing the demo password:** use the password originally
  used for that database, or deliberately reset the dedicated demo if appropriate.

For code verification on a host with Java 25:

```bash
cd demo
./mvnw verify
```

Keep review checkouts and submissions outside `demo/target`, which Maven treats
as generated build output. No `clean` is required for the command above.

The bootstrap has Windows/Docker operational evidence; native Linux/WSL2 host
and native cross-checkout verification remain deferred. Commerce frontend
journeys remain unexecuted without a supplied frontend. Swagger UI is the API
documentation/testing interface, not the storefront frontend.

When the bootstrap implementation is available, see its detailed
[usage/recovery guide](specs/014-demo-data-bootstrap/quickstart.md) and
[maintainer preparation instructions](tools/demo-bootstrap/README.md).

## Recommendation MVP

See [recommendation documentation](docs/recommendation.md).

## Restricted educational scope

This is a private, non-commercial university course project for team members,
the instructor and private instructor submission. Preserve source provenance.
Public redistribution and commercial use are prohibited. Public redistribution
verification is not applicable to the current scope; copyright clearance and reuse
permissions remain **UNVERIFIED**. Verify applicable permissions and reassess scope
before any future public redistribution or commercial use.

## Resetting Demo Data (`--fresh`)

The bootstrap system supports two startup modes:

- **Normal mode:** Preserves existing data and imports the dataset only when necessary.
- **Fresh mode (`--fresh`):** Deletes the existing demo database records and reimports the selected approved dataset.

### Available Commands

| Command | Purpose | Resets Database |
|---|---|---|
| `setup-dev` | Build helper, fetch source and artifacts, and start the backend | No |
| `start-dev` | Start an existing compatible installation | No |
| `setup-dev --fresh` | Prepare source and artifacts, reset the database, and import again | Yes |
| `start-dev --fresh` | Reset the database using the existing prepared source and artifact | Yes |

### When to Use `--fresh`

| Scenario | Use `--fresh`? |
|---|---|
| First-time setup on a machine without an existing demo database | No |
| Normal daily startup | No |
| Restarting Docker Desktop or your computer | No |
| Pulling ordinary Java source code changes | No |
| Rebuilding the backend Docker image | No |
| Changing the JWT secret | No |
| Switching to a new approved dataset that is incompatible with the existing database | Yes, if data loss is acceptable |
| Encountering `DATASET_INCOMPATIBLE` after verifying the new release | Yes, if data loss is acceptable |
| Restoring the original demo dataset after testing | Yes |
| Removing all accounts, orders, reviews and other activity created during testing | Yes |
| Applying a new demo account password to all designated demo accounts through reimport | Yes, if a full reset is intended |
| Recovering from an interrupted import | No, try normal startup first |
| Encountering artifact checksum or compatibility errors | No, resolve the compatibility issue first |
| Encountering Docker or network errors | No |

> **WARNING**
>
> Fresh mode is destructive. Do not use it as the default startup mode or as a
> general solution to every bootstrap error.

### Option 1 — Full Setup With a Fresh Database

Use this option when:

- You have pulled a new backend implementation.
- The maintainer has published a new compatible demo artifact.
- You need to download missing source data or artifacts.
- You intentionally want to replace the existing demo database.

#### Windows PowerShell

```powershell
.\scripts\setup-dev.ps1 --fresh
```

#### Linux / Ubuntu / WSL2

```bash
bash scripts/setup-dev.sh --fresh
```

The setup script will:

1. Validate the local environment.
2. Build the bootstrap helper Docker image.
3. Prepare the pinned Catalog-Data source if missing.
4. Fetch missing demo artifact versions.
5. Verify the selected artifact and its compatibility.
6. Invoke the startup script in fresh mode.
7. Request explicit confirmation before resetting the database.
8. Reset and reinitialize the dedicated demo database.
9. Import the approved dataset and required images.
10. Start the backend and verify readiness.

Existing source checkouts and artifact directories are not automatically
overwritten, even when `--fresh` is supplied.

If they are incompatible, follow the instructions in
[Updating From an Older Dataset Release](#updating-from-an-older-dataset-release)
before running this command.

### Option 2 — Fresh Startup Using Existing Artifacts

Use this option when:

- You have already completed the setup process.
- The bootstrap helper image is available.
- The required Catalog-Data source and approved artifact are available locally.
- You want to restore the original demo dataset without downloading everything again.

#### Windows PowerShell

```powershell
.\scripts\start-dev.ps1 --fresh
```

#### Linux / Ubuntu / WSL2

```bash
bash scripts/start-dev.sh --fresh
```

Unlike `setup-dev --fresh`, this command does not fetch missing source data or
artifacts or rebuild the bootstrap helper image.

It uses the existing prepared local environment.

### Confirming the Reset

Both fresh-mode commands require explicit confirmation.

When prompted, type exactly:

```text
RESET backend_demo
```

The confirmation is case-sensitive.

If the confirmation does not match, the reset is cancelled.

### What Happens During Fresh Mode?

Fresh mode performs a controlled reset of the dedicated local demo environment:

1. Verify the environment configuration and resource ownership.
2. Verify the approved artifact, source revision, importer and migration fingerprints.
3. Reset the dedicated `backend_demo` database.
4. Clean importer-owned storage objects and checkpoints.
5. Recreate the database schema using Flyway migrations.
6. Import the approved product images into LocalStack.
7. Import the approved business records into PostgreSQL.
8. Initialize the designated demo accounts using the configured demo password.
9. Verify the imported dataset.
10. Start the Spring Boot backend.
11. Verify backend readiness.

The reset is restricted to the dedicated local demo environment.

### What Is Deleted and What Is Preserved?

| Resource | Behavior During Fresh Mode |
|---|---|
| Existing PostgreSQL business records | Deleted |
| User-created accounts | Deleted |
| User-created orders and shopping carts | Deleted |
| User-created reviews and wishlists | Deleted |
| Existing database schema | Recreated through Flyway |
| Bootstrap initialization metadata | Recreated |
| Importer-owned product image objects | Cleaned and reimported |
| Importer-owned image checkpoints | Cleaned and recreated |
| Non-importer-owned storage objects | Preserved |
| PostgreSQL Docker volume | Preserved |
| Catalog-Data source checkout | Preserved |
| Downloaded demo artifacts | Preserved |
| `.env.local` | Preserved |
| Backend source code | Preserved |
| Git commit history | Preserved |
| Unrelated Docker resources | Preserved |

Although the PostgreSQL Docker volume is preserved, all records inside the
dedicated `backend_demo` database are deleted.

Fresh mode does not provide automatic backups or an undo mechanism.

### Switching Between Demo Artifact Versions

The selected demo artifact is configured in `.env.local`:

```dotenv
DEMO_BOOTSTRAP_ARTIFACT=.private/demo-bootstrap/artifacts/demo-v10
```

Changing this value alone does not replace the existing database.

The database records the identity of the artifact and importer used during
its original initialization.

If the newly selected artifact has a different identity, normal startup
may report:

```json
{
  "code": "DATASET_INCOMPATIBLE",
  "message": "Existing dataset/importer identity differs; normal startup never reseeds it",
  "result": "FAIL"
}
```

This is intentional behavior designed to prevent accidental data loss.

To switch to another approved and compatible artifact:

1. Stop the current backend.
2. Back up any important database records.
3. Update `DEMO_BOOTSTRAP_ARTIFACT` in `.env.local`.
4. Ensure the selected artifact is compatible with the current backend.
5. Ensure the required source and artifact are available.
6. Run `setup-dev --fresh` or `start-dev --fresh`.
7. Confirm the database reset.
8. Verify backend readiness.

Do not assume that every downloaded artifact version is compatible with
the current backend implementation.

### Upgrading an Older Demo Installation to V55

Collaborators who previously initialized an older demo release may encounter
`DATASET_INCOMPATIBLE` after updating the repository.

If you do not need to preserve your previous demo activity:

1. Update Backend-SWE to the current implementation.
2. Preserve your existing `.env.local` and private credentials.
3. Install the approved V55 artifact and select it in `.env.local`:

   ```dotenv
   DEMO_BOOTSTRAP_ARTIFACT=.private/demo-bootstrap/artifacts/demo-v10
   ```

4. Back up incompatible source checkouts or artifact directories if necessary,
   following the dataset update instructions.
5. Run the full setup in fresh mode.

Windows PowerShell:

```powershell
.\scripts\setup-dev.ps1 --fresh
```

Linux / Ubuntu / WSL2:

```bash
bash scripts/setup-dev.sh --fresh
```

When prompted, enter:

```text
RESET backend_demo
```

After successful initialization, use normal startup for subsequent runs.

If you need to preserve the existing database, do not use fresh mode.
Continue using its matching backend, importer and artifact release until
an approved upgrade procedure is available.

### Important Notes About Environment Variables

Fresh mode uses the current `.env.local` configuration.

The `DEMO_BOOTSTRAP_PASSWORD` value is used when initializing the designated
demo accounts again.

However, fresh mode does not recreate the PostgreSQL Docker volume or
automatically change the existing PostgreSQL user's credentials.

Keep the original `LOCAL_DB_PASSWORD` and `LOCAL_DB_USER` for an existing
installation unless you have explicitly migrated its database credentials.

Changing `JWT_SECRET` may invalidate previously issued access tokens.
A database reset is not required solely because the JWT secret changes.

### Handling Errors During Fresh Mode

If fresh mode reports one of the following errors:

- `ARTIFACT_CHECKSUM`
- `SOURCE_REVISION_MISMATCH`
- `MIGRATION_INCOMPATIBLE`
- Importer compatibility errors
- Startup script fingerprint errors
- `TARGET_MISMATCH`

Resolve the underlying compatibility or configuration problem first.

Fresh mode does not bypass checksum, compatibility, release approval or
resource ownership verification.

If the reset or import has already started and subsequently fails, inspect
the bootstrap report before retrying.

Bootstrap reports are available under:

```text
.private/demo-bootstrap/reports/
```

Do not repeatedly run fresh mode without understanding the previous
failure. Normal startup may be able to resume an interrupted initialization.

### After a Successful Reset

Once fresh initialization has completed successfully, return to normal
startup commands.

Windows PowerShell:

```powershell
.\scripts\start-dev.ps1
```

Linux / Ubuntu / WSL2:

```bash
bash scripts/start-dev.sh
```

Subsequent normal starts preserve existing data and skip the full business
import when the existing dataset remains compatible.

### Prohibited Reset Alternatives

Do not use broad Docker cleanup commands as substitutes for the guarded
fresh-mode reset:

```bash
docker compose down -v
docker volume prune
docker system prune -a --volumes
```

These commands may remove persistent data or resources outside the intended
demo reset scope.

Always prefer the guarded `--fresh` workflow when intentionally resetting
the dedicated demo database.
