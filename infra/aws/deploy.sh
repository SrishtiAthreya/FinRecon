#!/usr/bin/env bash
# Builds both images, pushes them to ECR, registers a new backend task definition and rolls the ECS service.
# Prerequisites (one-time, see infra/aws/README.md): ECR repos, ECS cluster + services, RDS, S3 bucket, secrets, ALB.
set -euo pipefail

: "${AWS_REGION:?set AWS_REGION}"
: "${AWS_ACCOUNT_ID:?set AWS_ACCOUNT_ID}"
: "${S3_BUCKET:?set S3_BUCKET}"
: "${RDS_ENDPOINT:?set RDS_ENDPOINT}"
: "${APP_DOMAIN:?set APP_DOMAIN}"
CLUSTER="${CLUSTER:-finrecon}"
IMAGE_TAG="${IMAGE_TAG:-$(git rev-parse --short HEAD)}"
REGISTRY="${AWS_ACCOUNT_ID}.dkr.ecr.${AWS_REGION}.amazonaws.com"
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"

aws ecr get-login-password --region "$AWS_REGION" | docker login --username AWS --password-stdin "$REGISTRY"

docker build -t "$REGISTRY/finrecon-backend:$IMAGE_TAG" "$ROOT/backend"
docker build -t "$REGISTRY/finrecon-frontend:$IMAGE_TAG" "$ROOT/frontend"
docker push "$REGISTRY/finrecon-backend:$IMAGE_TAG"
docker push "$REGISTRY/finrecon-frontend:$IMAGE_TAG"

export AWS_REGION AWS_ACCOUNT_ID S3_BUCKET RDS_ENDPOINT APP_DOMAIN IMAGE_TAG
envsubst < "$ROOT/infra/aws/task-definition.json" > /tmp/finrecon-taskdef.json
TASK_ARN=$(aws ecs register-task-definition --cli-input-json file:///tmp/finrecon-taskdef.json \
  --query 'taskDefinition.taskDefinitionArn' --output text)

aws ecs update-service --cluster "$CLUSTER" --service finrecon-backend --task-definition "$TASK_ARN" >/dev/null
aws ecs wait services-stable --cluster "$CLUSTER" --services finrecon-backend
echo "Deployed backend $IMAGE_TAG ($TASK_ARN)"
echo "Frontend image pushed: $REGISTRY/finrecon-frontend:$IMAGE_TAG (update its service the same way, or serve dist/ from S3 + CloudFront)"
