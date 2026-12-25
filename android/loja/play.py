"""Envia o Phup ao teste interno do Google Play e publica versões em produção.

    play.py enviar app-release.aab
    play.py publicar 10|25|50|100|pausar

O acesso vem de PLAY_TOKEN, um código do Google que vale por poucos minutos.
"""

import json
import os
import sys
import urllib.error
import urllib.request
from pathlib import Path

PACKAGE = "br.com.kobbo.phup"
HOST = os.environ.get("PLAY_HOST", "https://androidpublisher.googleapis.com")
NOTES = Path(__file__).parent / "novidades"
MAX_NOTES = 500  # Limite do Google Play.


class PlayError(Exception):
    pass


def call(method, path, body=None, upload=False):
    prefix = "/upload" if upload else ""
    url = f"{HOST}{prefix}/androidpublisher/v3/applications/{PACKAGE}/edits{path}"
    data = body if upload else json.dumps(body or {}).encode()
    request = urllib.request.Request(url, data=None if method in ("GET", "DELETE") else data, method=method)
    request.add_header("Authorization", f"Bearer {os.environ['PLAY_TOKEN']}")
    request.add_header("Content-Type", "application/octet-stream" if upload else "application/json")
    try:
        with urllib.request.urlopen(request, timeout=300) as response:
            return json.loads(response.read() or b"{}")
    except urllib.error.HTTPError as error:
        text = error.read().decode(errors="replace")
        try:
            text = json.loads(text)["error"]["message"]
        except (ValueError, KeyError, TypeError):
            pass
        raise PlayError(f"O Google Play respondeu {error.code}: {text}") from None
    except OSError as error:
        raise PlayError(f"Sem resposta do Google Play: {error}") from None


class Edit:
    """Um conjunto de mudanças: ou todas valem, ou nenhuma."""

    def __enter__(self):
        self.id = call("POST", "")["id"]
        self.done = False
        return self

    def __exit__(self, *_):
        if not self.done:
            try:
                call("DELETE", f"/{self.id}")
            except PlayError:
                pass  # O Google descarta sozinho o que não foi confirmado.

    def releases(self, track):
        return call("GET", f"/{self.id}/tracks/{track}").get("releases", [])

    def save(self, track, releases):
        call("PUT", f"/{self.id}/tracks/{track}", {"track": track, "releases": releases})
        call("POST", f"/{self.id}:commit")
        self.done = True


def release_notes():
    notes = []
    for file in sorted(NOTES.glob("*.txt")):
        text = file.read_text(encoding="utf-8").strip()
        if not text or len(text) > MAX_NOTES:
            raise PlayError(f"{file.name} precisa ter de 1 a {MAX_NOTES} caracteres; tem {len(text)}.")
        notes.append({"language": file.stem, "text": text})
    return notes


def newest(release):
    return max((int(code) for code in release.get("versionCodes", [])), default=0)


def send(bundle, status="completed"):
    notes = release_notes()
    try:
        with Edit() as edit:
            code = int(call("POST", f"/{edit.id}/bundles?uploadType=media", bundle, upload=True)["versionCode"])
            current = max(map(newest, edit.releases("internal")), default=0)
            if current >= code:
                raise PlayError(f"O teste interno já tem a versão {current}, igual ou mais nova que a {code}.")
            edit.save("internal", [{"versionCodes": [str(code)], "status": status, "releaseNotes": notes}])
    except PlayError as error:
        # Antes da primeira publicação, o Google só aceita rascunhos.
        if status == "completed" and "draft app" in str(error).lower():
            return send(bundle, "draft")
        raise
    if status == "draft":
        return f"Versão {code} enviada como rascunho. Libere no Play Console, em Teste interno."
    return f"Versão {code} liberada no teste interno."


def publish(choice):
    if choice not in ("10", "25", "50", "100", "pausar"):
        raise PlayError(f"Escolha inválida: {choice}")
    with Edit() as edit:
        live = edit.releases("production")
        if choice == "pausar":
            rolling = [release for release in live if release["status"] == "inProgress"]
            if not rolling:
                raise PlayError("Não há publicação parcial para pausar. Uma versão que já chegou a todos só sai com uma versão nova.")
            for release in rolling:
                release["status"] = "halted"
            edit.save("production", live)
            return f"Publicação da versão {newest(rolling[0])} pausada."

        tested = [release for release in edit.releases("internal") if release["status"] == "completed"]
        if not tested:
            raise PlayError("Nenhuma versão liberada no teste interno.")
        release = max(tested, key=newest)
        code = newest(release)
        complete = [old for old in live if old["status"] == "completed"]
        current = max(map(newest, complete), default=0)
        if current >= code:
            raise PlayError(f"A versão {current} já está em produção para todos.")
        new = {"versionCodes": release["versionCodes"], "releaseNotes": release.get("releaseNotes", [])}
        if choice == "100":
            edit.save("production", [new | {"status": "completed"}])
            return f"Versão {code} enviada para produção, para todos."
        if not complete:
            raise PlayError("A primeira publicação precisa ser para todos: escolha 100.")
        # Quem ficou fora da porcentagem continua com a versão anterior.
        edit.save("production", [new | {"status": "inProgress", "userFraction": int(choice) / 100}, *complete])
        return f"Versão {code} enviada para produção, para {choice}% das pessoas."


def main(args):
    try:
        if len(args) == 2 and args[0] == "enviar":
            message = send(Path(args[1]).read_bytes())
        elif len(args) == 2 and args[0] == "publicar":
            message = publish(args[1])
        else:
            sys.exit(__doc__)
    except PlayError as error:
        print(f"::error::{' '.join(str(error).split())}")
        return 1
    print(f"::notice::{message}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
