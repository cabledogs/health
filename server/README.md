# MacroTrack home server

Does the AI work for the app: reads label photos, understands spoken meals, and searches the web for foods and restaurant menus.
Your Gemini API key stays here and never goes on the phone.

It is one Docker container that uses only port 1987, so it won't clash with other containers.

## Start the container

1. In this folder, run `cp .env.example .env` and put your Gemini API key in `.env`.
2. Run `docker compose up -d --build`.
3. Create your account as described under [Accounts](#accounts).

### Unraid

Unraid has no Docker Compose or git by default, so use its terminal and these commands instead:

```bash
mkdir -p /mnt/user/appdata/macrotrack/build /mnt/user/appdata/macrotrack/data && cd /mnt/user/appdata/macrotrack && chown 99:100 data
```
```bash
curl -L https://github.com/cabledogs/health/archive/refs/heads/main.tar.gz | tar xz -C build --strip-components=2 health-main/server
```
```bash
read -rsp "Paste your Gemini API key, then press Enter: " K && echo "GEMINI_API_KEY=$K" > key.env && chmod 600 key.env && unset K
```
```bash
docker build -t macrotrack-server build
```
```bash
docker run -d --name macrotrack-server --restart unless-stopped -p 1987:1987 --user 99:100 --env-file key.env -v /mnt/user/appdata/macrotrack/data:/data macrotrack-server
```
Then create your account as described under [Accounts](#accounts). To update later, run `docker rm -f macrotrack-server`, then the `cd` folder, download,
build and run commands again. Your accounts are kept in `data`.

## Accounts

Create an account, using any name you like in place of `myname`. It asks for a password of at least 10 characters, and nothing shows as you type.

```bash
docker exec -it macrotrack-server account add myname
```

With Docker Compose, use `docker compose exec server` in place of `docker exec -it macrotrack-server`.

- Change a password: run the same command again. Every phone signed in to that account has to sign in again.
- See accounts: `account list`. Delete one: `account remove myname`.

Passwords are stored only as salted hashes. Ten wrong passwords for an account block sign-in to it for 15 minutes.

## Nginx Proxy Manager

Add a Proxy Host:

| Tab | Setting | Value |
|---|---|---|
| Details | Domain Names | `health.hurm.cloud` |
| Details | Scheme | `https` |
| Details | Forward Hostname / IP | the local IP address of the machine running this container |
| Details | Forward Port | `1987` |
| SSL | SSL Certificate | Request a new certificate, with Force SSL on |
| Advanced (gear icon in newer versions) | Custom Nginx Configuration | the two lines below |

```
proxy_read_timeout 400s;
proxy_send_timeout 400s;
```

The scheme must be `https`, because the container encrypts its own traffic. The longer timeouts matter: menu searches can take
minutes and nginx gives up after 60 seconds by default. Leave Access List on "Publicly Accessible"; the app's sign-in protects the server.

You don't need to open port 1987 on your router. If `health.hurm.cloud` goes through Cloudflare's proxy (orange cloud), switch it to
"DNS only", because Cloudflare cuts off long requests.

## Connect the app

Open Goals, scroll to Home server, enter your username and password, then tap Sign in.

The app needs a trusted HTTPS certificate, which Nginx Proxy Manager provides, so your password is only ever sent to your own server.

**Cost and privacy.** Get a key at https://aistudio.google.com/apikey. API use is billed separately from the
Gemini app, but Google AI Pro and Ultra (not Plus) include monthly API credits: https://aistudio.google.com/docs/google-ai-plans explains how to
claim them. See https://ai.google.dev/gemini-api/docs/pricing for free limits and prices. On the free tier, Google may use what you send,
label photos included, to improve its products. `DAILY_LIMIT` caps requests per day. This server stores no meals or photos.

**Web search.** Google appears to leave web search out of the free API tier for this model. Without billing, label photos and spoken meals still work,
restaurants use the saved menus described below, and the "Search the web" buttons show an error.

**Recipes.** The phone opens recipe links itself and uses the nutrition the page publishes. Pasted recipes, and pages without nutrition,
come here to be estimated by Gemini; that doesn't use web search.

**Restaurants.** The server answers from saved menus for over 50 US chains without using Gemini. Gemini is only asked when someone taps
"Search the web with Gemini".

**Model.** The default is `gemini-3.8-flash`. To use another, set `GEMINI_MODEL` in `.env` (or add it as a line in `key.env` on Unraid)
and recreate the container.

**Update:** `git pull`, then `docker compose up -d --build`.
