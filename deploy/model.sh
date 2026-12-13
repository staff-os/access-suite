#!/bin/sh
set -eu
cd "$(dirname "$0")"
case "$1" in install|configure) ;; *) exit 2 ;; esac
for instance in ${INSTANCES:-studio-a studio-b}; do
  case "$instance" in studio-a|studio-b) ;; *) exit 2 ;; esac
  c="acs-$instance-api-1"
  docker cp site-model.py "$c:/tmp/site-model.py"
  docker cp ../infrastructure/model/openai_api_compatible-0.0.87.difypkg "$c:/tmp/openai.difypkg"
  if [ "$1" = "configure" ]; then
    : "${MODEL_NAME:?需要设置 MODEL_NAME}" "${MODEL_URL:?需要设置 MODEL_URL}"
    docker exec -e MODEL_API_KEY -e PYTHONPATH=/app/api "$c" python /tmp/site-model.py configure "$MODEL_NAME" "$MODEL_URL"
  else
    docker exec -e PYTHONPATH=/app/api "$c" python /tmp/site-model.py install
  fi
done
