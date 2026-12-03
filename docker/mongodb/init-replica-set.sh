#!/usr/bin/env bash
set -euo pipefail

RS_NAME="${MONGO_RS_NAME:-rs0}"
MEMBERS_RAW="${MONGO_RS_MEMBERS:-mongo1:27017,mongo2:27018,mongo3:27019}"
INIT_ENDPOINT="${MONGO_RS_INIT_ENDPOINT:-mongo1:27017}"
WAIT_ATTEMPTS="${MONGO_RS_WAIT_ATTEMPTS:-60}"

IFS=',' read -r -a MEMBERS <<< "$MEMBERS_RAW"

MEMBER_JSON=""
for index in "${!MEMBERS[@]}"; do
  priority=1
  if [ "$index" -eq 0 ]; then priority=2; fi
  if [ -n "$MEMBER_JSON" ]; then MEMBER_JSON+=","; fi
  MEMBER_JSON+=" { _id: $index, host: '${MEMBERS[$index]}', priority: $priority }"
done

echo "[mongo-init] replica set ${RS_NAME} members: ${MEMBERS[*]}"

REACHABLE=""
for attempt in $(seq 1 "$WAIT_ATTEMPTS"); do
  if mongosh --host "$INIT_ENDPOINT" --quiet --eval "db.adminCommand({ ping: 1 })" >/dev/null 2>&1; then
    REACHABLE=1
    break
  fi
  sleep 2
done

if [ -z "$REACHABLE" ]; then
  echo "[mongo-init] ${INIT_ENDPOINT} is not reachable"
  exit 1
fi

INIT_STATE=$(mongosh --host "$INIT_ENDPOINT" --quiet --eval 'try { rs.status(); print("EXISTS"); } catch (e) { print("MISSING"); }')

if [ "$INIT_STATE" = "MISSING" ]; then
  mongosh --host "$INIT_ENDPOINT" --quiet --eval "rs.initiate({ _id: '${RS_NAME}', members: [${MEMBER_JSON} ] })"
  echo "[mongo-init] replica set initiated"
else
  echo "[mongo-init] replica set already initialized, skipping initiate"
fi

for attempt in $(seq 1 "$WAIT_ATTEMPTS"); do
  STATE=$(mongosh --host "$INIT_ENDPOINT" --quiet --eval 'const status = rs.status(); const primary = status.members.filter(m => m.stateStr === "PRIMARY"); const healthy = status.members.every(m => m.health === 1); print(status.members.length === 3 && healthy && primary.length === 1 ? "READY" : "WAIT");' 2>/dev/null || echo "WAIT")
  if [ "$STATE" = "READY" ]; then
    echo "[mongo-init] replica set ready"
    mongosh --host "$INIT_ENDPOINT" --quiet --eval 'rs.status().members.forEach(m => print("  " + m.name + " " + m.stateStr + " health=" + m.health))'
    exit 0
  fi
  sleep 2
done

echo "[mongo-init] replica set did not reach a single healthy primary in time"
mongosh --host "$INIT_ENDPOINT" --quiet --eval 'rs.status().members.forEach(m => print("  " + m.name + " " + m.stateStr + " health=" + m.health))' || true
exit 1
