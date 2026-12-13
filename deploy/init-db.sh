#!/bin/sh
set -eu
psql -v ON_ERROR_STOP=1 -U postgres -d postgres -v kc="$KC_DB_PASSWORD" -v nacos="$NACOS_DB_PASSWORD" -v iam="$IAM_DB_PASSWORD" <<'SQL'
CREATE USER kc PASSWORD :'kc';
CREATE USER nacos PASSWORD :'nacos';
CREATE USER iam PASSWORD :'iam';
CREATE DATABASE access_iam OWNER iam;
CREATE DATABASE access_keycloak OWNER kc;
CREATE DATABASE access_nacos OWNER nacos;
REVOKE CONNECT ON DATABASE access_keycloak FROM PUBLIC;
REVOKE CONNECT ON DATABASE access_nacos FROM PUBLIC;
REVOKE CONNECT ON DATABASE access_iam FROM PUBLIC;
SQL
psql -v ON_ERROR_STOP=1 -U nacos -d access_nacos -f /init/pg-schema.sql
