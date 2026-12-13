#!/usr/bin/env bash
# 所有操作都限定为站点目录内声明的项目。升级和回退要求数据库向后兼容。
set -Eeuo pipefail
umask 077
cd "$(dirname "$0")"
root="$(cd .. && pwd -P)"
dc(){ local stack=$1;shift;docker compose --env-file .env -f "$stack.yaml" "$@"; }
studio(){ local site=$1;shift;docker compose --env-file "runtime/$site/studio.env" -f studio.yaml "$@"; }
# 挂载文件需允许容器内非 root 用户读取。站点目录限制为属主进入，凭据不做递归放权。
permissions(){
  chmod 700 "$root" runtime
  chmod 600 .env
  chmod 644 init-db.sh studio-init.sql runtime/ca.crt runtime/edge.p12 runtime/access-realm.json runtime/redis.conf
  chmod 644 ./*.conf ./*.js ./*.html ./studio-patch/*.py ../access-*/target/*.jar
  chmod -R u+rwX,go+rX,go-w ../access-portal/dist ../infrastructure
}
preflight(){
  for tool in docker python3 openssl tar gzip sha256sum curl;do command -v "$tool" >/dev/null;done
  test "$(uname -m)" = x86_64
  test "$(id -u)" = 0
  docker compose version --short
  docker info -f '{{.ServerVersion}}'
  python3 -c 'import requests,sys;assert sys.version_info>=(3,9)'
  if [ -e .env ];then
    for file in core infra example;do dc "$file" config --quiet;done
    for s in studio-a studio-b; do
      if [ -f "runtime/$s/studio.env" ];then studio "$s" config --quiet;fi
    done
  fi
  for j in gateway iam example;do test -s "../access-$j/target/access-$j.jar";done
  test -s ../access-portal/dist/index.html
  df -h "$root" |tail -1
}
verify(){
  local url
  url=$(sed -n 's/^ORIGIN=//p' .env)
  curl -fsS --max-time 15 --cacert runtime/ca.crt "$url/portal/" |grep -q 'id="app"'
  for path in auth/session:401 internal/v1/routes:404;do
    code=$(curl -sS --max-time 12 --cacert runtime/ca.crt -o /dev/null -w '%{http_code}' "$url/${path%:*}")
    test "$code" = "${path#*:}"
  done
  for s in studio-a studio-b;do
    test "$(studio "$s" exec -T db psql -U studio -d studio -Atc 'select count(*) from tenants')" -ge 1
    studio "$s" exec -T entry wget -q -T 8 -O - http://api:5001/health |grep -q 'ok'
  done
  dc infra exec -T postgres psql -U iam -d access_iam -Atc "select instance_key,enabled from product_instance order by 1"
  echo '门户、会话边界、工作区和数据库检查通过'
}
load_images(){
  if [ -s ../images.lock ];then
    (cd ..;sha256sum -c SHA256SUMS --quiet)
    if [ -s ../images.tar.gz ];then gzip -dc ../images.tar.gz |docker load;fi
    while read -r tag image;do
      test "$(docker image inspect "$tag" -f '{{.Id}}')" = "$image"
    done < ../images.lock
  fi
}
wait_studio(){
  local revision
  revision=$(cat studio-revision.txt) || return 2
  [[ "$revision" =~ ^[a-zA-Z0-9_-]+$ ]] || { echo "请配置产品迁移版本"; return 2; }
  for i in {1..200};do
    if studio "$1" exec -T api curl -fsS --max-time 5 http://127.0.0.1:5001/health 2>/dev/null|grep -q ok &&
       studio "$1" exec -T db psql -U studio -Atc 'select version_num from alembic_version' 2>/dev/null|grep -Fxq -- "$revision";then return;fi
    sleep 6
  done
  echo "$1 未就绪，请检查迁移记录";return 2
}
start(){
  permissions
  dc infra up -d --pull never
  python3 nacos.py
  if [ ! -f runtime/idp.ready ];then python3 idp.py;touch runtime/idp.ready;fi
  local addr
  addr=$(docker inspect acs-infra-keycloak-1 -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}')
  curl --noproxy '*' -fsS --retry 90 --retry-all-errors --retry-delay 3 --max-time 8 "http://$addr:8080/idp/realms/access/protocol/openid-connect/certs" >/dev/null
  python3 bundles.py
  install -d -o 10001 -g 10001 -m 700 runtime/report
  dc core up -d --pull never
  dc example up -d --pull never
  python3 studio.py
  for s in studio-a studio-b;do studio "$s" up -d --pull never db cache api plugin web agent sandbox;done
  for s in studio-a studio-b;do wait_studio "$s";studio "$s" up -d --pull never worker socket entry;done
  python3 studio-setup.py
  for s in studio-a studio-b; do studio "$s" exec -T entry nginx -s reload;done
  verify
}
stop(){
  dc core stop gateway portal
  dc example stop
  for s in studio-a studio-b;do studio "$s" stop;done
  dc core stop iam
  dc infra stop
}
backup(){
  local dest="$root/backups/$(date +%Y%m%d-%H%M%S)"
  mkdir -p "$dest"
  chmod 700 "$dest"
  for db in access_iam access_keycloak access_nacos;do
    dc infra exec -T postgres pg_dump -U postgres -Fc "$db" >"$dest/$db.dump"
  done
  for s in studio-a studio-b;do
    for db in studio studio_plugin;do
      studio "$s" exec -T db pg_dump -U studio -Fc "$db" >"$dest/$s-$db.dump"
    done
  done
  for s in studio-a studio-b;do
    studio "$s" exec -T -u 0 sandbox tar -czf - -C /home . > "$dest/$s-home.tgz"
  done
  tar -czf "$dest/data.tgz" --exclude='*/test-users.json' --exclude='*/plugin/cwd' .env runtime
  tar -czf "$dest/release.tgz" -C "$root" --exclude='deploy/runtime' --exclude='deploy/.env' deploy contracts infrastructure access-portal/dist access-gateway/target/access-gateway.jar access-iam/target/access-iam.jar access-example/target/access-example.jar
  (cd "$dest";sha256sum *.dump *.tgz >SHA256SUMS)
  echo "$dest"
}
restore_test(){
  local dir=$1
  (cd "$dir";sha256sum --quiet -c SHA256SUMS)
  local tmp="acs-restore-$(date +%s)-$$"
  docker run --network none --rm -d --name "$tmp" --tmpfs /var/lib/postgresql/data:rw,size=1g -e POSTGRES_PASSWORD="$(openssl rand -hex 20)" postgres:16-alpine >/dev/null
  trap "docker stop '$tmp' >/dev/null" EXIT
  for i in {1..90};do
    if docker exec "$tmp" pg_isready -h 127.0.0.1 -U postgres >/dev/null 2>&1;then break;fi
    sleep 2
  done
  test "$(find "$dir" -maxdepth 1 -name '*.dump'|wc -l)" -eq 7
  for db in "$dir"/*.dump;do
    local testdb
    testdb=$(basename "$db" .dump)
    docker exec "$tmp" createdb -U postgres "$testdb"
    docker exec -i "$tmp" pg_restore -U postgres -O -x --exit-on-error -d "$testdb" < "$db"
    docker exec "$tmp" psql -U postgres -d "$testdb" -Atc "select current_database(), count(*) from pg_tables where schemaname='public'"
  done
}
release(){
  local folder
  folder="$(cd "$1" && pwd -P)"
  test "$folder" != "$root"
  (cd "$folder";sha256sum -c SHA256SUMS --quiet)
  test -d "$folder/deploy" && test ! -e "$folder/deploy/.env" && test ! -e "$folder/deploy/runtime" || return 2
  backup
  stop
  for name in deploy contracts infrastructure access-portal access-gateway access-iam access-example docs README.md;do cp -a "$folder/$name" "$root/";done
  (cd "$folder/deploy";load_images)
  bash "$root/deploy/ops.sh" start
}
case "${1:-}" in
  preflight) preflight ;;
  install) test ! -e .env || { echo '已有站点，请使用 start';exit 2; }
    preflight
    # 避免从其他目录接管已存在的同名站点项目和数据卷。
    for project in acs-core acs-infra acs-example acs-studio-a acs-studio-b;do
      if [ -n "$(docker ps -aq --filter "label=com.docker.compose.project=$project")" ] ||
         [ -n "$(docker volume ls -q --filter "label=com.docker.compose.project=$project")" ];then
        echo "$project 已存在，请在原有站点目录操作";exit 2
      fi
    done
    load_images;python3 bootstrap.py "${2:?需要站点 IP}" "${3:-18443}";start ;;
  start) test -s .env;start ;;
  stop) stop ;;
  status) for stack in infra core example;do dc "$stack" ps;done
    for s in studio-a studio-b;do studio "$s" ps;done ;;
  logs) case "${2:-}" in
    infra|core|example) dc "$2" logs --tail 100 ;;
    studio-a|studio-b) studio "$2" logs --tail 100 ;;
    *) echo '需要指定服务组';exit 2;;esac ;;
  backup) backup ;;
  restore-test) restore_test "${2:?需要备份目录}" ;;
  upgrade|rollback) release "${2:?需要已校验且数据库兼容的发行目录}" ;;
  verify) verify ;;
  *) echo 'ops.sh preflight | install IP [端口] | start | status | stop | logs 服务组 | backup | restore-test 备份目录 | upgrade 发行目录 | rollback 发行目录 | verify';exit 2 ;;
esac
