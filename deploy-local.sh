#!/usr/bin/env bash
set -Eeuo pipefail

PROJECT_DIR="/c/Users/sajha/jio-work-space/learning/bulk-email-support"
cd "$PROJECT_DIR"

if [[ ! -f pom.xml || ! -f docker-compose.yml ]]; then
  echo "ERROR: pom.xml or docker-compose.yml not found"
  exit 1
fi

echo "Step 1: Building Spring Boot JAR..."

if [[ -x ./mvnw ]]; then
  ./mvnw -B clean package -DskipTests
else
  mvn -B clean package -DskipTests
fi

echo "step 2.1" down compose

docker compose down

echo "Step 2.2: Building and restarting Docker app..."

docker compose up -d --build app

echo "Step 3: Showing application logs..."

docker compose logs -f --tail=100 app
