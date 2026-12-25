#!/usr/bin/env bash
# Liga o GitHub ao Google Play sem senha guardada. Rode uma vez no Cloud Shell
# (shell.cloud.google.com), com a conta dona do projeto. Pode repetir sem problema.
set -euo pipefail

PROJECT="${1:-phup-8e385}"
REPOSITORY_ID=1507725507 # tamadeu/phup
POOL=github
PROVIDER=phup
ACCOUNT="github-play@$PROJECT.iam.gserviceaccount.com"

in_pool=(--project="$PROJECT" --location=global)

gcloud services enable androidpublisher.googleapis.com iam.googleapis.com \
  iamcredentials.googleapis.com sts.googleapis.com --project="$PROJECT"

gcloud iam service-accounts describe "$ACCOUNT" --project="$PROJECT" >/dev/null 2>&1 ||
  gcloud iam service-accounts create github-play --project="$PROJECT" \
    --display-name="GitHub envia o Phup ao Google Play"

gcloud iam workload-identity-pools describe "$POOL" "${in_pool[@]}" >/dev/null 2>&1 ||
  gcloud iam workload-identity-pools create "$POOL" "${in_pool[@]}" --display-name="GitHub"

# Só a main deste repositório entra.
gcloud iam workload-identity-pools providers describe "$PROVIDER" "${in_pool[@]}" \
  --workload-identity-pool="$POOL" >/dev/null 2>&1 ||
  gcloud iam workload-identity-pools providers create-oidc "$PROVIDER" "${in_pool[@]}" \
    --workload-identity-pool="$POOL" \
    --issuer-uri="https://token.actions.githubusercontent.com" \
    --attribute-mapping="google.subject=assertion.sub,attribute.repository_id=assertion.repository_id" \
    --attribute-condition="assertion.repository_id == '$REPOSITORY_ID' && assertion.ref == 'refs/heads/main'"

pool_name=$(gcloud iam workload-identity-pools describe "$POOL" "${in_pool[@]}" --format="value(name)")

# Uma conta recém-criada pode demorar alguns segundos para aparecer.
for attempt in 1 2 3 4 5 6; do
  gcloud iam service-accounts add-iam-policy-binding "$ACCOUNT" --project="$PROJECT" \
    --role=roles/iam.workloadIdentityUser \
    --member="principalSet://iam.googleapis.com/$pool_name/attribute.repository_id/$REPOSITORY_ID" >/dev/null && break
  [ "$attempt" = 6 ] && exit 1
  sleep 10
done

cat <<FIM

Pronto. Falta:

1. No Play Console, em "Usuários e permissões", convide:
   $ACCOUNT

2. No GitHub, em Settings > Secrets and variables > Actions > Variables, crie:
   PLAY_ACCOUNT   $ACCOUNT
   PLAY_PROVIDER  $pool_name/providers/$PROVIDER
FIM
