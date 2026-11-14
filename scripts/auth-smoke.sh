#!/usr/bin/env bash
# Quick manual test of the login API. Run the backend first, then:  bash scripts/auth-smoke.sh
# Needs the admin from local.properties (swiftdrop.admin.email / swiftdrop.admin.password).
BASE=${BASE:-http://localhost:8080/api}
ADMIN_EMAIL=${ADMIN_EMAIL:-admin@swiftdrop.lk}
ADMIN_PASSWORD=${ADMIN_PASSWORD:-Admin12345}
JAR=$(mktemp)

echo "1) register a customer";   curl -s -X POST $BASE/auth/register/customer -H 'Content-Type: application/json' \
  -d '{"fullName":"Test Customer","email":"customer1@example.com","phone":"0771234567","password":"Passw0rd1"}'; echo
echo "2) login on the customer form"; curl -s -c $JAR -X POST $BASE/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"customer1@example.com","password":"Passw0rd1","role":"CUSTOMER"}' | tee /tmp/sd-login.json; echo
TOKEN=$(sed -E 's/.*"token":"([^"]+)".*/\1/' /tmp/sd-login.json)
echo "3) wrong role on the courier form (expect 403)"; curl -s -X POST $BASE/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"customer1@example.com","password":"Passw0rd1","role":"COURIER"}'; echo
echo "4) wrong password (expect 401)"; curl -s -X POST $BASE/auth/login -H 'Content-Type: application/json' \
  -d '{"email":"customer1@example.com","password":"nope","role":"CUSTOMER"}'; echo
echo "5) my profile (needs the token)"; curl -s $BASE/users/me -H "Authorization: Bearer $TOKEN"; echo
echo "6) profile without a token (expect 401)"; curl -s -o /dev/null -w "%{http_code}\n" $BASE/users/me
echo "7) refresh using the cookie"; curl -s -b $JAR -c $JAR -X POST $BASE/auth/refresh; echo
echo "8) admin login on the admin form"; curl -s -X POST $BASE/auth/login -H 'Content-Type: application/json' \
  -d "{\"email\":\"$ADMIN_EMAIL\",\"password\":\"$ADMIN_PASSWORD\",\"role\":\"ADMIN\"}"; echo
echo "9) customer token on an admin route (expect 403)"; curl -s -o /dev/null -w "%{http_code}\n" $BASE/admin/users -H "Authorization: Bearer $TOKEN"
rm -f $JAR
