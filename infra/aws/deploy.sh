#!/usr/bin/env bash
# Runs ON the EC2 host (as root, via SSM Run Command from .github/workflows/deploy.yml).
# Usage: deploy.sh <owner/repo> <git-sha>
# Idempotent: fetches the compose file for that commit, pulls the SHA-tagged images, restarts changed services.
set -euo pipefail
REPO="$1"; SHA="$2"; DIR=/opt/ims
[[ "$SHA" =~ ^[0-9a-f]{40}$ ]] || { echo "invalid sha: $SHA" >&2; exit 2; }

IMDS_TOKEN=$(curl -fsS -X PUT http://169.254.169.254/latest/api/token -H "X-aws-ec2-metadata-token-ttl-seconds: 60")
REGION=$(curl -fsS -H "X-aws-ec2-metadata-token: $IMDS_TOKEN" http://169.254.169.254/latest/meta-data/placement/region)
param() { aws ssm get-parameter --region "$REGION" --with-decryption --name "$1" --query Parameter.Value --output text; }

mkdir -p "$DIR" && cd "$DIR"
curl -fsSL "https://raw.githubusercontent.com/$REPO/$SHA/infra/aws/docker-compose.prod.yml" -o docker-compose.yml

SITE_ADDRESS=$(param /ims/site_address)
umask 077
cat > .env <<ENV
IMAGE_PREFIX=ghcr.io/${REPO,,}
IMAGE_TAG=$SHA
POSTGRES_PASSWORD=$(param /ims/postgres_password)
IMS_JWT_SECRET=$(param /ims/jwt_secret)
SITE_ADDRESS=$SITE_ADDRESS
COOKIE_SECURE=$([[ "$SITE_ADDRESS" == :* ]] && echo false || echo true)
ENV

docker compose pull --quiet
docker compose up -d --wait --wait-timeout 300 --remove-orphans
docker image prune -af --filter "until=168h" > /dev/null
echo "deployed $SHA"
docker compose ps --format 'table {{.Service}}\t{{.Status}}'
