# massif-estate

Commands for a repository that runs a product at its sites with [simplon](https://github.com/marcozwyssig/simplon):
make a site's machine, its secrets, prepare the host, deploy the stack. The package names no product; every name, path
and list comes from the repository's manifest.

| Command | What it does |
|---|---|
| `carrier` | Makes the SSH key and the passwords once, writes the public key into the manifest, asks for the Proxmox token and runs simplon's `deploy carrier`. |
| `secrets` | Writes the site's secrets file: random values for the names under `generate:`, `?` for those you fill in. Never overwrites one. |
| `host` | Makes the key OpenBao opens itself with, or puts the kept one back on a new machine, and shows it. Fetches Portainer's certificate into the repository. |
| `up`, `down`, `stop`, `start`, `version` | Runs simplon's command of that name with the site's values, through an SSH tunnel to Portainer. `up` first checks that the stack is what is pushed. |

The order for a new site: `carrier`, commit; `secrets`, fill in every `?`; `host`, keep the key in your password
manager, commit; `up`.

## Set it up

`src/python/orchestrator/requirements.txt`, then `./<product>.sh support launchers` for the lock file:

    simplon==0.101.0
    massif-estate==<version>

The manifest, for a product `acme` with a site `north`:

```yaml
estate:
  sites: deploy                        # deploy/prod/north/site.env, and portainer.pem beside it
  secrets: ~/.config/acme              # ~/.config/acme/prod/north.env and north-carrier.env
  ssh_key: ~/.ssh/acme-carrier
  host_from: SITE_HOST                 # the name in site.env that holds the machine's address
  unseal_key_from: ACME_UNSEAL_KEY_FILE   # the name in site.env that holds the path of OpenBao's key there
  version_file: deploy/stack/VERSION   # the version `up` deploys
  generate: [ACME_DB_PASSWORD]         # secrets any random value will do for

commands:
  carrier: { impl: "massif_estate.commands:carrier", help: "Make the site's machine." }
  secrets: { impl: "massif_estate.commands:secrets", help: "Write the site's secrets file." }
  host:    { impl: "massif_estate.commands:host", help: "Prepare the site's machine." }
  up:      { impl: "massif_estate.commands:up", help: "Deploy the version the repository names." }
  down:    { impl: "massif_estate.commands:down", help: "Remove the site's stack." }
  stop:    { impl: "massif_estate.commands:stop", help: "Stop the site's stack without removing it." }
  start:   { impl: "massif_estate.commands:start", help: "Start the site's stopped stack again." }
  version: { impl: "massif_estate.commands:version", help: "Print the version the site's stack runs." }

cd:
  deploy:
    tasks:
      carrier: { command: carrier }
      secrets: { command: secrets }
      host:    { command: host }
      up:      { command: up }
      down:    { command: down }
      stop:    { command: stop }
      start:   { command: start }
      version: { command: version }
```

Then `./acme.sh prod-north deploy secrets`, and so on. The commands carry the names of simplon's own, do what the site
needs around them, and then run simplon's. Bind `up` to `up` and not to `deploy:up`: simplon's alone makes none of
these checks. An environment without `sites:` has its files in a directory of its own name. The carrier, the prefix of
Portainer's variables and the names of the secrets are read from the manifest as simplon has them.

## From 0.2.0 to 0.2.1

`machine` is now `carrier`, and `stack up` is `up`; `down`, `stop`, `start` and `version` likewise. The old names are gone.

1. Pin `simplon==0.101.0` or newer and the new `massif-estate`.
2. In the manifest, take the lines under `commands:` and `cd: deploy: tasks:` from above. The tasks bound to `deploy:carrier`,
   `deploy:up`, `deploy:down`, `deploy:stop`, `deploy:start` and `deploy:version` go.
3. `./<product>.sh support launchers`.

Machines, keys, secrets files and the state under `deploy/carriers` stay as they are.

## What to know

- **Value files** hold `NAME=value` lines and are read as text, never run by a shell. A comment needs a space before its
  `#`. `$(...)`, `${...}` and backticks are refused outside single quotes.
- **`site.env` is committed.** A name the manifest calls secret is refused there.
- **Portainer's address** in it is `https://localhost:<port>`: the tunnel opens that port on your machine, and a port in
  use stops the command. The certificate is added to the authorities your system knows.
- **It needs your own machine**, with `ssh`, `ssh-keygen` and `git`. On simplon's container route the commands stop and
  say so. `carrier` and `host` need a terminal.
- **The Proxmox token** is asked for each time and kept nowhere.
