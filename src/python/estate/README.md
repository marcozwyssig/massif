# massif-estate

Commands for a repository that runs a product at its sites with [simplon](https://github.com/marcozwyssig/simplon):
make a site's machine, its secrets, prepare the host, deploy the stack. The package names no product; every name, path
and list comes from the repository's manifest.

| Command | What it does |
|---|---|
| `machine` | Makes the SSH key and the passwords once, writes the public key into the manifest, asks for the Proxmox token and runs simplon's `deploy carrier`. |
| `secrets` | Writes the site's secrets file: random values for the names under `generate:`, `?` for those you fill in. Never overwrites one. |
| `host` | Makes the key OpenBao opens itself with, or puts the kept one back on a new machine, and shows it. Fetches Portainer's certificate into the repository. |
| `stack up\|down\|stop\|start\|version` | Runs simplon's command of that name with the site's values, through an SSH tunnel to Portainer. `up` first checks that the stack is what is pushed. |

The order for a new site: `machine`, commit; `secrets`, fill in every `?`; `host`, keep the key in your password
manager, commit; `stack up`.

## Set it up

`src/python/orchestrator/requirements.txt`, then `./<product>.sh support launchers` for the lock file:

    simplon==0.100.0
    massif-estate==<version>

The manifest, for a product `acme` with a site `north`:

```yaml
estate:
  sites: deploy                        # deploy/prod/north/site.env, and portainer.pem beside it
  secrets: ~/.config/acme              # ~/.config/acme/prod/north.env and north-carrier.env
  ssh_key: ~/.ssh/acme-carrier
  host_from: SITE_HOST                 # the name in site.env that holds the machine's address
  unseal_key_from: ACME_UNSEAL_KEY_FILE   # the name in site.env that holds the path of OpenBao's key there
  version_file: deploy/stack/VERSION   # the version `stack up` deploys
  generate: [ACME_DB_PASSWORD]         # secrets any random value will do for

commands:
  machine: { impl: "massif_estate.commands:machine", help: "Make the site's machine." }
  secrets: { impl: "massif_estate.commands:secrets", help: "Write the site's secrets file." }
  host:    { impl: "massif_estate.commands:host", help: "Prepare the site's machine." }
  stack:   { impl: "massif_estate.commands:stack", help: "up, down, stop, start or version." }

cd:
  deploy:
    tasks:
      machine: { command: machine }
      secrets: { command: secrets }
      host:    { command: host }
      stack:   { command: stack }
      # simplon's own, which the four above call
      carrier: { command: "deploy:carrier" }
      up:      { command: "deploy:up" }
      down:    { command: "deploy:down" }
      stop:    { command: "deploy:stop" }
      start:   { command: "deploy:start" }
      version: { command: "deploy:version" }
```

Then `./acme.sh prod-north deploy secrets`, and so on. Always deploy with `stack up`: simplon's own `up` makes none of
its checks. An environment without `sites:` has its files in a directory of its own name. The carrier, the prefix of
Portainer's variables and the names of the secrets are read from the manifest as simplon has them.

## What to know

- **Value files** hold `NAME=value` lines and are read as text, never run by a shell. A comment needs a space before its
  `#`. `$(...)`, `${...}` and backticks are refused outside single quotes.
- **`site.env` is committed.** A name the manifest calls secret is refused there.
- **Portainer's address** in it is `https://localhost:<port>`: the tunnel opens that port on your machine, and a port in
  use stops the command. The certificate is added to the authorities your system knows.
- **It needs your own machine**, with `ssh`, `ssh-keygen` and `git`. On simplon's container route the commands stop and
  say so. `machine` and `host` need a terminal.
- **The Proxmox token** is asked for each time and kept nowhere.
