#!/bin/bash
# Updates the MacroTrack server on Unraid. Accounts, menus and keys are kept.
# If a new version doesn't start, the one before it is put back.
# Run it with: bash /mnt/user/appdata/macrotrack/update.sh

folder=${MACROTRACK_DIR:-/mnt/user/appdata/macrotrack}
source=${MACROTRACK_SOURCE:-https://github.com/cabledogs/health/archive/refs/heads/main.tar.gz}

say() { echo; echo "== $*"; }
stop() { echo; echo "$*" >&2; exit 1; }

run_server() { docker run -d --name macrotrack-server --restart unless-stopped -p 1987:1987 "${@:2}" --user 99:100 --env-file key.env -v "$folder/data:/data" "$1" >/dev/null; }
# The account page is on port 1988. If something else has that port, the server runs without the page.
start_server() {
    run_server "$1" -p 1988:1988 --label 'net.unraid.docker.webui=http://[IP]:[PORT:1988]/' && return 0
    docker rm -f macrotrack-server >/dev/null 2>&1
    run_server "$1" && echo "Port 1988 couldn't be used, so the account page is off. Everything else works."
}
show_page() {
    docker port macrotrack-server 1988 >/dev/null 2>&1 || return 0
    local ip; ip=$(ip -4 route get 1.1.1.1 2>/dev/null | sed -n 's/.* src \([0-9.]*\).*/\1/p')
    echo; echo "Add or remove people at: http://${ip:-YOUR-SERVER-ADDRESS}:1988"
    docker exec macrotrack-server admin code
}
server_answers() { for _ in $(seq 40); do curl -skf -m 3 https://127.0.0.1:1987/health >/dev/null && return 0; sleep 1; done; return 1; }

update_server() {
    say "Downloading"
    rm -rf build.new; mkdir build.new
    curl -fL --progress-bar "$source" | tar xz -C build.new --strip-components=2 health-main/server || stop "The download failed. Nothing was changed."
    [ -s build.new/macrotrack-server.jar ] && [ -s build.new/Dockerfile ] || stop "The download is incomplete. Nothing was changed."

    say "Building"
    docker tag macrotrack-server:latest macrotrack-server:previous 2>/dev/null
    docker build -q -t macrotrack-server build.new >/dev/null || stop "The build failed. The server you have is still running."
    rm -rf build; mv build.new build

    say "Restarting the server"
    docker rm -f macrotrack-server >/dev/null 2>&1
    if ! start_server macrotrack-server || ! server_answers; then
        docker logs --tail 20 macrotrack-server
        docker image inspect macrotrack-server:previous >/dev/null 2>&1 || stop "The server didn't start. The lines above say why."
        docker rm -f macrotrack-server >/dev/null 2>&1
        docker tag macrotrack-server:previous macrotrack-server:latest
        start_server macrotrack-server
        stop "The new version didn't start, so the one before it is running again. The lines above say why."
    fi
    docker rmi macrotrack-server:previous >/dev/null 2>&1
    echo "The server is running."
}

# Changes an AI container that keeps hundreds of MB while idle into one that lets go of nearly all of it.
update_ai() {
    docker inspect macrotrack-ai >/dev/null 2>&1 || return 0
    cmp -s build/ai.ini ai/macrotrack.ini && docker inspect -f '{{.Config.Cmd}}' macrotrack-ai | grep -q models-preset && return 0
    say "Setting up the AI so it uses less while idle"
    local image; image=$(docker inspect -f '{{.Config.Image}}' macrotrack-ai)
    docker rm -f macrotrack-ai-old >/dev/null 2>&1
    docker stop macrotrack-ai >/dev/null; docker rename macrotrack-ai macrotrack-ai-old
    cp ai/macrotrack.ini ai/macrotrack.ini.old 2>/dev/null; cp build/ai.ini ai/macrotrack.ini
    echo "Testing it. This can take a few minutes."
    if docker run -d --name macrotrack-ai --restart unless-stopped --device /dev/dri -p 172.17.0.1:8081:8080 --health-interval 5m -v "$folder/ai:/root/.cache" "$image" \
        --models-preset /root/.cache/macrotrack.ini --models-max 1 >/dev/null && ai_answers; then
        docker rm macrotrack-ai-old >/dev/null; rm -f ai/macrotrack.ini.old
        echo "The AI answers, and stops using memory when it's idle."
    else
        docker logs --tail 12 macrotrack-ai
        docker rm -f macrotrack-ai >/dev/null 2>&1; docker rename macrotrack-ai-old macrotrack-ai; docker start macrotrack-ai >/dev/null
        [ -f ai/macrotrack.ini.old ] && mv ai/macrotrack.ini.old ai/macrotrack.ini || rm -f ai/macrotrack.ini
        echo "That didn't work, so the AI is back to how it was and keeps working. The lines above say why."
    fi
}
ai_answers() { for _ in 1 2 3 4 5 6; do docker exec macrotrack-server homeai && return 0; sleep 10; done; return 1; }

main() {
    set -o pipefail
    cd "$folder" 2>/dev/null && [ -f key.env ] || stop "There's no MacroTrack in $folder yet. Follow the installation steps first."
    exec 9>.update.lock
    if command -v flock >/dev/null && ! flock -n 9; then stop "An update is already running."; fi
    update_server
    update_ai
    # The next run uses the newest version of this script.
    cp build/update.sh update.sh.new && mv update.sh.new update.sh
    say "Done"
    show_page
}
main "$@"; exit
