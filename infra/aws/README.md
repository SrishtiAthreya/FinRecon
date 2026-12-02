# Deploying FinRecon on AWS

```
                    ┌──────────────── Route 53 + ACM (HTTPS) ────────────────┐
                    ▼                                                         │
             Application Load Balancer                                        │
        /api/*  │                     │  /*                                   │
                ▼                     ▼                                       │
   ECS Fargate: finrecon-backend   ECS Fargate: finrecon-frontend (nginx)    │
     (2+ tasks, private subnets)     (or: S3 + CloudFront for dist/)          │
        │            │                                                        │
        │            └──► S3  (raw uploaded files, SSE, versioning, no public access)
        └──► RDS for MySQL 8 (Multi-AZ, private subnets, encrypted, automated backups)

   Secrets Manager: finrecon/db-password, finrecon/jwt-secret   ·   CloudWatch Logs: /ecs/finrecon-backend
```

## Why these services

| Need | Service | Notes |
|------|---------|-------|
| Run the API without managing servers | **ECS Fargate** | Stateless containers; scale on CPU or ALB request count. |
| Relational, transactional store | **RDS for MySQL 8** | Multi-AZ for failover; Flyway migrates the schema on startup. |
| Keep every original file (audit, re-processing) | **S3** | `STORAGE_TYPE=s3`; objects are content-addressed by SHA-256 and written with SSE-AES256. |
| No secrets in images or task definitions | **Secrets Manager** | Injected as env vars by ECS (`secrets` block). |
| TLS, routing | **ALB + ACM** | Path rule `/api/*` → backend target group (health check `/actuator/health`), default → frontend. |
| Observability | **CloudWatch Logs/Alarms** | Alarm on 5xx count, target response time, RDS CPU/free storage. |

## One-time setup (console or CLI)

1. **Networking** – a VPC with 2 public subnets (ALB) and 2 private subnets (ECS tasks, RDS), NAT gateway for outbound.
2. **RDS** – MySQL 8.0/8.4, database `finrecon`, user `finrecon`, in the private subnets; security group allows 3306 only from the backend task security group.
3. **S3** – bucket (e.g. `finrecon-raw-<account>`), Block Public Access on, default encryption on, versioning on.
4. **Secrets Manager** – `finrecon/db-password` and `finrecon/jwt-secret` (`openssl rand -base64 48`).
5. **IAM** – execution role `finrecon-ecs-execution` (AmazonECSTaskExecutionRolePolicy + `secretsmanager:GetSecretValue` on the two secrets); task role `finrecon-backend-task` with `backend-task-policy.json`.
6. **ECR** – repositories `finrecon-backend` and `finrecon-frontend`.
7. **ECS** – cluster `finrecon`; services `finrecon-backend` (port 8080) and `finrecon-frontend` (port 80) behind the ALB.
   For the frontend task set `NGINX_RESOLVER=169.254.169.253`; with ALB path routing the nginx `/api` proxy isn't used.
8. **CloudWatch** – log group `/ecs/finrecon-backend`.

## Deploying a new version

```bash
export AWS_REGION=ap-south-1 AWS_ACCOUNT_ID=123456789012 \
       S3_BUCKET=finrecon-raw-123456789012 RDS_ENDPOINT=finrecon.xxxx.ap-south-1.rds.amazonaws.com \
       APP_DOMAIN=finrecon.example.com
./infra/aws/deploy.sh
```

The script builds and pushes both images, renders `task-definition.json`, registers it, and waits for the backend
service to become stable (rolling deployment; the ALB health check gates traffic).

## Cost-conscious demo option

For a portfolio demo, a single **EC2 t3.small** running `docker compose up -d` (with RDS or the bundled MySQL) is
enough. Put it behind Caddy or an ALB for HTTPS and set `STORAGE_TYPE=s3` with an instance profile for S3 access.
Stop the instance when not demoing.
