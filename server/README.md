# MacroTrack home server

Does the AI work for the app: reads label photos, understands spoken meals, and searches restaurant menus.
Your Gemini API key stays here and never goes on the phone.

It is one Docker container that uses only port 1987, so it won't clash with other containers.

## Start the container

1. In this folder, run `cp .env.example .env` and put your Gemini API key in `.env`.
2. Run `docker compose up -d --build`.
3. Run `docker compose logs server` to see your access code.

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
```bash
docker logs macrotrack-server
```

The last command shows your access code. To update later, run `docker rm -f macrotrack-server`, then the `cd` folder, download,
build and run commands again. Your access code is kept in `data`.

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
minutes and nginx gives up after 60 seconds by default. Leave Access List on "Publicly Accessible"; the access code protects the server.

You don't need to open port 1987 on your router. If `health.hurm.cloud` goes through Cloudflare's proxy (orange cloud), switch it to
"DNS only", because Cloudflare cuts off long requests.

## Connect the app

Open Goals, scroll to Home server, enter the access code, then tap Save and test.

**No proxy?** Forward TCP port 1987 on your router to this machine instead. The app finds it by itself and checks that the server knows
your access code before trusting its certificate.

**Cost and privacy.** Get a key at https://aistudio.google.com/apikey. Requests use your Google account's Gemini plan; see
https://ai.google.dev/gemini-api/docs/pricing for current free limits and prices. On the free tier, Google may use what you send,
label photos included, to improve its products. `DAILY_LIMIT` caps requests per day. This server stores no meals or photos.

**Model.** The default is `gemini-3.8-flash`. To use another, set `GEMINI_MODEL` in `.env` (or add it as a line in `key.env` on Unraid)
and recreate the container.

**Update:** `git pull`, then `docker compose up -d --build`.
