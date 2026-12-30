# MacroTrack home server

Does the AI work for the app: works out nutrition from photos of food and labels, understands spoken meals, and searches the web for foods and restaurant menus.
It can use an AI on your own graphics card, Google Gemini, or both. A Gemini API key stays here and never goes on the phone.

It is one Docker container that uses port 1987, and 1988 for an account page at home, so it won't clash with other containers.

## Start the container

1. In this folder, run `cp .env.example .env` and put your Gemini API key in `.env`. With [your own AI](#your-own-ai) the key is optional.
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
docker run -d --name macrotrack-server --restart unless-stopped -p 1987:1987 -p 1988:1988 --user 99:100 --env-file key.env -v /mnt/user/appdata/macrotrack/data:/data macrotrack-server
```
Then create your account as described under [Accounts](#accounts). Your accounts are kept in `data`.

To update later, run this. It downloads, builds and restarts everything, and puts the previous version back if the new one doesn't start:

```bash
bash /mnt/user/appdata/macrotrack/build/update.sh
```

## Accounts

The easiest way is the account page, at `http://` followed by the server's address and `:1988`, such as `http://192.168.1.10:1988`. On Unraid it also opens from the container's icon, under **WebUI**. There you can add people, change passwords and remove accounts.

The first time, it asks for a setup code and lets you choose the page's own password. The update script shows the code, and so does `docker exec macrotrack-server admin code`. Forgot the password? `docker exec macrotrack-server admin reset` lets you choose a new one and leaves everyone's account as it is.

The page is meant for home only. It refuses anything that comes through a reverse proxy or a domain name, so don't forward port 1988 or add it to Nginx Proxy Manager. It uses plain `http`, so what you type isn't encrypted on your own network.

If you start the container by hand, add `-p 1988:1988` to the `docker run` command to get the page.

### From the command line

Create an account, using any name you like in place of `myname`. It asks for a password of at least 10 characters, and nothing shows as you type.

```bash
docker exec -it macrotrack-server account add myname
```

With Docker Compose, use `docker compose exec server` in place of `docker exec -it macrotrack-server`.

- Change a password: run the same command again. Every phone signed in to that account has to sign in again.
- See accounts: `account list`. Delete one: `account remove myname`.

Passwords are stored only as salted hashes. Ten wrong passwords for an account block sign-in to it for 15 minutes.

## Friends

People with an account on this server can find each other by username in the app, under **Today**, then **Friends**. Once both have agreed, they can send each other recipes and meals. The server never shows anyone's diary, because it doesn't have it.

What's sent waits in `friends.json` in the data folder until it's deleted in the app, up to the 50 newest per person. Deleting an account also removes its friends and what it was sent.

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

## Restaurant menus

Looking up restaurants doesn't use Gemini or count toward `DAILY_LIMIT`:

- **Over 300 chains**, sit-down ones included, are looked up live at [HealthyFastFood](https://healthyfastfood.org), so new items show up when it adds them. Its free plan
  is for personal use and doesn't allow copying whole menus, so nothing is kept past the day. Without a key it answers 30 requests a day, and after that the saved menus are used.
  A free key from https://healthyfastfood.org/profile#api-key raises that to 500: put `HFF_API_KEY=...` in `.env` or `key.env` and recreate the container.
- **Saved menus** for over 50 chains, plus Skyline Chili, Gold Star Chili and Frisch's Big Boy (whose numbers are from 2018 or earlier).
- **Local places** read from their own websites: Pinchers, Doc Ford's, El Nopal, Valle Escondido and Montgomery Inn to begin with.

Once a day, and when it first starts, the server refreshes the list of chains and the saved menus, and opens each local place's menu page. It does the same when someone
looks a place up and the last check is over an hour old: they get the saved menu right away, and changes show up in the app when they're found. When a page has changed,
your own AI reads what's new on it, or Gemini reads all of it if there is no AI at home or it fails. For places added by website, that covers the menu and nutrition pages found there. Anything that fails is retried hourly, up to four times. New dishes are marked "New on the menu" in the app for 30 days and listed in `docker logs macrotrack-server`.
The starting five don't publish nutrition, so their numbers are estimates. Published numbers are used where a restaurant has them, and the app says which is which. If a page can't be read, the last menu is kept.

Some restaurants' websites refuse anything but a person's browser. For those, the server looks for the menu on [Allmenus](https://www.allmenus.com) around Cincinnati and Bonita Springs, says so in the app, and
goes back to the restaurant's own site as soon as it answers. Such a copy can be out of date. In the app, "Open its website and read it here" opens the site on the phone and sends its current menu to the server, which then keeps that one.
The menus of Valle Escondido and Giulietta's come with the app, because their sites refuse servers. Their numbers are estimates of what the menu says is on each plate.

To add a restaurant from the app, open Eat out and enter its website. The server looks through the site for nutrition and menu pages, PDFs included, and follows the
restaurant from then on. Your own AI reads a menu piece by piece, which can take a while; the dishes it has so far can already be looked up, and it stops whenever someone logs a meal. Adding a website counts as one request toward `DAILY_LIMIT`. Links to devices on your home network are refused.

From the Unraid terminal:

```bash
docker exec macrotrack-server menu list
```
```bash
docker exec macrotrack-server menu add "Restaurant name" https://their-site.example/menu
```

`menu remove "Restaurant name"` stops following a place, including ones added in the app, and `menu check` checks now.

Some sites only let people in. The app then opens the site on the phone, and its "Read this menu" button sends the page to the server. Those menus are saved too, but the server can't check them for changes. `menu list` shows such problems. You can also make a folder named after the restaurant inside `menus` in the data folder
(`/mnt/user/appdata/macrotrack/data/menus/Restaurant name` on Unraid), put photos or a PDF of the menu in it, and run `menu check`.

**Cost and privacy.** Get a key at https://aistudio.google.com/apikey. API use is billed separately from the
Gemini app, but Google AI Pro and Ultra (not Plus) include monthly API credits: https://aistudio.google.com/docs/google-ai-plans explains how to
claim them. See https://ai.google.dev/gemini-api/docs/pricing for free limits and prices. On the free tier, Google may use what you send,
photos included, to improve its products. `DAILY_LIMIT` caps requests per day. This server stores no meals or photos.

**Web search.** Google appears to leave web search out of the free API tier for this model. Without billing, photos and spoken meals still work,
restaurants work as described under [Restaurant menus](#restaurant-menus), and the "Search the web" buttons show an error.

**Recipes.** The phone searches recipe sites itself and shows those rated 4.8 stars or higher. It also opens recipe links and uses the nutrition the page publishes. Pasted recipes, and pages without nutrition,
come here to be estimated by Gemini; that doesn't use web search.

**Is the key working?** This asks each model one small question and prints how long it took:

```bash
docker exec macrotrack-server gemini
```

**Models.** Meals you type or say that go to Gemini use `gemini-3.5-flash-lite`, which answers sooner; `GEMINI_FAST_MODEL` changes it. If it fails, the main model answers,
and it steps in for the main model on photos, recipes and menus. The main model's default is `gemini-3.8-flash`. To use another, set `GEMINI_MODEL` in `.env` (or add it as a line in `key.env` on Unraid)
and recreate the container.

## Your own AI

Optional. A small AI on your own graphics card can do most of the work, with Gemini only as the fallback. It is Qwen3-VL 4B, run by
[llama.cpp](https://github.com/ggml-org/llama.cpp), and needs a card with about 6 GB of memory, such as an Intel Arc A380.

| What | Your own AI | When Gemini is asked |
|---|---|---|
| Nutrition labels | reads them | the label's calories don't match its other numbers |
| Meals you type or say | splits them into foods | a food isn't in any of the lists below, or something you said got lost |
| Photos of food | names what it sees and how much | a food isn't in any of the lists below |
| Meal ideas from the planner | thinks up the dishes; USDA has the numbers | it has no usable ideas |
| Menus on restaurants' websites, PDFs and photos | lists the dishes and what's on the plate; the restaurant or USDA has the numbers | a dish has foods without numbers, or it can't read the menu |
| Recipes, searching the web | can't | always |

Small AIs remember nutrition badly, so yours never makes up the numbers. They come from USDA's list, Open Food Facts and restaurant menus. Only the foods without
numbers go to Gemini, not the whole meal. If Gemini fails too, your own AI gives a rough estimate. Portions judged from a photo are rough either way, so check them.

With `LOCAL_AI_URL` set, `GEMINI_API_KEY` can be left out. The last row of the table then doesn't work, and the app says so when something needs it.

On Unraid, start it like this. It downloads about 3.5 GB when it's first used. `/dev/dri` is the graphics card, and `172.17.0.1` keeps it reachable only from this machine.

```bash
cd /mnt/user/appdata/macrotrack && mkdir -p ai && cp build/ai.ini ai/macrotrack.ini
```
```bash
docker run -d --name macrotrack-ai --restart unless-stopped --device /dev/dri -p 172.17.0.1:8081:8080 --health-interval 5m -v /mnt/user/appdata/macrotrack/ai:/root/.cache ghcr.io/ggml-org/llama.cpp:server-vulkan --models-preset /root/.cache/macrotrack.ini --models-max 1
```

After 10 minutes without use, the server shuts the AI down, which frees the graphics card's memory and nearly all of the container's. It starts again by itself, so the next photo takes a little longer.

Then tell the server about it, and recreate the `macrotrack-server` container:

```bash
echo "LOCAL_AI_URL=http://172.17.0.1:8081" >> /mnt/user/appdata/macrotrack/key.env
```

This checks that it answers, and how fast:

```bash
docker exec macrotrack-server homeai
```

If that takes more than about 15 seconds, it's probably not using the graphics card. This lists the cards it can see:

```bash
docker run --rm --device /dev/dri ghcr.io/ggml-org/llama.cpp:server-vulkan --list-devices
```

**Update with Docker Compose:** `git pull`, then `docker compose up -d --build`.
