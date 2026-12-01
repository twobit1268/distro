#!/usr/bin/env bash
# Builds the images, creates a kind cluster, loads the images into it and deploys everything.
#   ./scripts/kind-up.sh          then open http://localhost:8088
#   kind delete cluster --name distro   to tear down
set -euo pipefail
cd "$(dirname "$0")/.."

CLUSTER=distro
IMAGES=(odds-service bet-service wallet-service gateway frontend)

docker compose build "${IMAGES[@]}"

if ! kind get clusters | grep -qx "$CLUSTER"; then
  kind create cluster --config deploy/kind/kind-config.yaml
fi

for img in "${IMAGES[@]}"; do
  kind load docker-image "distro/$img:local" --name "$CLUSTER"
done

kubectl apply -k deploy/k8s
echo "Waiting for rollouts..."
kubectl -n distro rollout status statefulset/kafka --timeout=300s
for d in odds-service bet-service wallet-service gateway frontend; do
  kubectl -n distro rollout status "deployment/$d" --timeout=300s
done
echo "Ready: http://localhost:8088"
