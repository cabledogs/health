# MacroTrack home server

Does the AI work for the app: reads label photos, understands spoken meals, and searches restaurant menus.
Your Anthropic API key stays here and never goes on the phone.

It is one Docker container that uses only port 1987, so it won't clash with other containers.

1. Point `health.hurm.cloud` at your home's public IP address. If your DNS is at Cloudflare, set the record to "DNS only": its proxy doesn't carry port 1987.
2. On your router, forward TCP port 1987 to this machine.
3. In this folder, run `cp .env.example .env` and put your Anthropic API key in `.env`.
4. Run `docker compose up -d --build`.
5. Run `docker compose logs server` to see your access code.
6. In the app, open Goals, scroll to Home server, enter the access code, then tap Save and test.

**Security.** Traffic is encrypted with a certificate the server makes for itself. The app checks that the server knows your access code
before sending anything, then accepts only that certificate. A web browser will warn about it, which is expected.
Don't put a reverse proxy in front: it would replace the certificate.

**Works on mobile data but not at home?** Your router may not support reaching its own public address from inside. Add a local DNS
entry that points `health.hurm.cloud` at this machine's local IP address.

**Cost and privacy.** Each AI request is billed to your Anthropic account, web searches included. Also set a spend limit in the
Anthropic console. The model used (Claude Opus 5.6) requires Anthropic's 30-day data retention. This server stores no meals or photos.

**Update:** `git pull`, then `docker compose up -d --build`.
