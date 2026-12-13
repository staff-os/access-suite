#!/usr/bin/env bash
# 从当前站点提取编译产物与镜像，站点配置、业务数据和密钥不进入交付物。
set -Eeuo pipefail
umask 077
cd "$(dirname "$0")/.."
dest="$PWD/artifacts/access-suite-linux-amd64"
mkdir -p "$dest"
case "${1:-}" in
  images)
    mapfile -t list < <(for s in core infra example;do docker compose --env-file deploy/.env -f "deploy/$s.yaml" config --images;done
      docker compose --env-file deploy/runtime/studio-a/studio.env -f deploy/studio.yaml config --images)
    mapfile -t tags < <(printf '%s\n' "${list[@]}"|sort -u)
    test "${#tags[@]}" -ge 11
    : >"$dest/images.lock.tmp"
    for tag in "${tags[@]}";do
       test "$(docker image inspect "$tag" -f '{{.Architecture}}')" = amd64
       echo "$tag $(docker image inspect "$tag" -f '{{.Id}}')" >> "$dest/images.lock.tmp"
    done
    if [ -s "$dest/images.tar.gz" ] && cmp -s "$dest/images.lock.tmp" "$dest/images.lock";then echo '已存在同版本镜像';exit 0;fi
    nice -n 12 docker image save "${tags[@]}" | nice -n 12 gzip -1 >"$dest/images.tar.gz.partial"
    gzip -t "$dest/images.tar.gz.partial"
    mv "$dest/images.tar.gz.partial" "$dest/images.tar.gz"
    mv "$dest/images.lock.tmp" "$dest/images.lock"
    du -h "$dest/images.tar.gz" ;;
  files|app)
    if [ "$1" = app ];then
      primary="$dest"
      dest="$PWD/artifacts/access-suite-app-linux-amd64"
      mkdir -p "$dest"
      if [ -s "$primary/images.lock" ];then cp "$primary/images.lock" "$dest/images.lock";else cp "$primary/images.lock.tmp" "$dest/images.lock";fi
    else
      test -s "$dest/images.lock"
      test -s "$dest/images.tar.gz"
    fi
    mkdir -p "$dest/deploy"
    cp deploy/*.{yaml,py,sh,sql,conf,js,html} deploy/studio-revision.txt "$dest/deploy/"
    cp -a deploy/studio-patch "$dest/deploy/"
    chmod 700 "$dest"/deploy/*.sh
    chmod 644 "$dest/deploy/init-db.sh"
    cp README.md "$dest/"
    cp -a contracts infrastructure docs "$dest/"
    for name in gateway example iam;do
       mkdir -p "$dest/access-$name/target"
       cp "access-$name/target/access-$name.jar" "$dest/access-$name/target/"
    done
    mkdir -p "$dest/access-portal"
    # 只打包本次前端构建清单列出的静态文件，运行目录中可能存在旧版本的缓存文件。
    if [ -f access-portal/current.assets ];then
      while read -r file;do
        [[ "$file" != *..* && "$file" != /* ]]
        install -D -m 644 "access-portal/dist/$file" "$dest/access-portal/dist/$file"
      done <access-portal/current.assets
    else
      cp -a access-portal/dist "$dest/access-portal/"
    fi
    chmod -R u+rwX,go+rX,go-w "$dest/infrastructure" "$dest/access-portal/dist" "$dest/deploy/studio-patch"
    chmod 644 "$dest"/access-*/target/*.jar "$dest"/deploy/*.{conf,js,html,sql}
    python3 deploy/verify-release.py "$dest"
    test ! -e "$dest/deploy/.env"
    test ! -e "$dest/deploy/runtime"
    cd "$dest"
    find . -type f ! -name SHA256SUMS -print0 |sort -z |xargs -0 sha256sum >SHA256SUMS
    sha256sum -c SHA256SUMS --quiet
    du -sh . ;;
  *) echo 'package.sh images | files | app';exit 2 ;;
esac
