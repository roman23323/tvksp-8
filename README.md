# Проект по виртуализации клиент-серверных приложений

Этот проект - одна из практических работ по технологиям виртуализации клиент-серверных приложений.

Три микросервиса на Spring Boot, развёрнутые в кластере Kubernetes. Каждый сервис подключён к собственной СУБД PostgreSQL, для хранения токенов авторизации используется RedisDB, API-шлюзом выступает KrakenD (через него же проходит проверка авторизации), асинхронное взаимодействие реализовано через Kafka. Для наблюдаемости применены Prometheus и Grafana (мониторинг ресурсов контейнеров), Graylog (централизованный сбор логов) и Jaeger (трассировка запросов). Для создания сервисов используется Helm.

> На данный момент не все мониторинговые сервисы работают. Запросы к микросервисам работают корректно.
> Сейчас исследуются проблемы с трассировкой Jaeger, недоступностью некоторых адресов в Prometheus. 

## Архитектура

| Компонент | Назначение | Порт (в кластере) |
|---|---|---|
| `auth-service` | Регистрация, вход, выдача и проверка токенов | 8080 |
| `order-service` | Создание и просмотр заказов, публикация событий в Kafka | 8080 |
| `delivery-service` | Чтение доставок, подписка на события заказа | 8080 |
| `krakend` | API-шлюз, маршрутизация и проверка авторизации | 8080 |
| `postgres-{auth,order,delivery}` | Отдельная СУБД на каждый сервис | 5432 |
| `redis` | Хранение токенов авторизации | 6379 |
| `kafka` | Асинхронное взаимодействие сервисов | 9092 |
| `prometheus` / `grafana` | Мониторинг ресурсов контейнеров | 9090 / 3000 |
| `graylog` | Централизованный сбор логов (GELF) | 9000 (web), 12201/UDP (GELF) |
| `jaeger` | Трассировка запросов | 16686 (UI), 4318 (OTLP HTTP), 4317 (OTLP gRPC) |

Структура репозитория:

```
authService/          исходники Spring Boot + Dockerfile
deliveryService/      исходники Spring Boot + Dockerfile
orderService/         исходники Spring Boot + Dockerfile
infra/                манифесты инфраструктуры
  graylog.yaml        Graylog + MongoDB + OpenSearch
  jaeger.yaml         Jaeger all-in-one
  krakend.yaml        Deployment шлюза
  krakend.json        конфигурация KrakenD (монтируется в ConfigMap krakend-config)
  postgres-values.yaml   значения Helm-чарта Bitnami PostgreSQL
  prometheus-values.yaml значения Helm-чарта kube-prometheus-stack
  postgres-init.sql   создание пользователя мониторинга
  helm/microservice/  общий Helm-чарт для микросервисов
  helm/values-*.yaml  значения чарта для каждого сервиса
```

## Требования

- `minikube` с включённым Docker-драйвером (или другим драйвером, доступ к которому имеет `docker`)
- `kubectl`, настроенный на кластер minikube
- `helm` версии 3.x
- `docker` для сборки образов

## Запуск кластера и базовых Helm-чартов

Для работы всего стека кластеру Minikube требуется минимум 4 CPU и 10 ГБ RAM, а также включённый `metrics-server` для работы Horizontal Pod Autoscaler (HPA):

```bash
minikube start --driver=docker --cpus=4 --memory=10240mb
minikube addons enable metrics-server
```

Добавление репозиториев Helm:

```bash
helm repo add bitnami https://bitnami.com
helm repo add prometheus-community https://github.io
helm repo update
```

### 1. Базы данных PostgreSQL (паттерн «1 БД на 1 сервис»)

Сначала создаётся `ConfigMap` со скриптом `infra/postgres-init.sql`, который при старте каждой БД создаёт пользователя `monitoring_user` с ролью `pg_monitor`. Затем разворачиваются три независимых инстанса с PersistentVolume, ограничением `max_connections = 100` и включённым `postgres_exporter`:

```bash
kubectl create configmap postgres-init-script --from-file=init.sql=infra/postgres-init.sql

helm upgrade --install postgres-auth bitnami/postgresql -f infra/postgres-values.yaml \
  --set auth.username=auth_user \
  --set auth.password=auth_pass \
  --set auth.database=auth_db

helm upgrade --install postgres-order bitnami/postgresql -f infra/postgres-values.yaml \
  --set auth.username=order_user \
  --set auth.password=order_pass \
  --set auth.database=order_db

helm upgrade --install postgres-delivery bitnami/postgresql -f infra/postgres-values.yaml \
  --set auth.username=delivery_user \
  --set auth.password=delivery_pass \
  --set auth.database=delivery_db
```

### 2. Redis и Kafka

> В чартах Bitnami используется архивный репозиторий `bitnamilegacy`, так как публичные образы в основном каталоге ограничены.

```bash
# Redis для хранения токенов авторизации
helm upgrade --install redis bitnami/redis \
  --set image.repository=bitnamilegacy/redis \
  --set volumePermissions.image.repository=bitnamilegacy/os-shell \
  --set architecture=standalone \
  --set auth.enabled=false \
  --set master.persistence.enabled=false

# Kafka (режим KRaft без Zookeeper) с автосозданием топика orders
helm upgrade --install kafka bitnami/kafka \
  --set image.repository=bitnamilegacy/kafka \
  --set volumePermissions.image.repository=bitnamilegacy/os-shell \
  --set provisioning.image.repository=bitnamilegacy/kafka \
  --set controller.replicaCount=1 \
  --set controller.resourcesPreset=none \
  --set provisioning.resourcesPreset=none \
  --set listeners.client.protocol=PLAINTEXT \
  --set listeners.controller.protocol=PLAINTEXT \
  --set listeners.interbroker.protocol=PLAINTEXT \
  --set provisioning.enabled=true \
  --set provisioning.topics[0].name=orders \
  --set provisioning.topics[0].partitions=1 \
  --set provisioning.topics[0].replicationFactor=1
```

### 3. Prometheus и Grafana

```bash
helm upgrade --install monitoring prometheus-community/kube-prometheus-stack \
  -f infra/prometheus-values.yaml \
  --set alertmanager.enabled=false \
  --set nodeExporter.enabled=false
```


## Сборка образов

Образы микросервисов собираются локально на хост-машине через `docker`, после чего загружаются в `containerd` кластера Minikube:

```bash
docker build -t auth-service:1.0 ./authService
docker build -t order-service:1.0 ./orderService
docker build -t delivery-service:1.1 ./deliveryService

minikube image load auth-service:1.0
minikube image load order-service:1.0
minikube image load delivery-service:1.1
```

Проверить, что образы загружены в кластер, можно командой:

```bash
minikube image ls | grep service
```

## Развёртывание инфраструктуры

```bash
kubectl apply -f infra/graylog.yaml
kubectl apply -f infra/jaeger.yaml
```

Конфигурацию KrakenD нужно создать из `infra/krakend.json` перед применением Deployment:

```bash
kubectl create configmap krakend-config \
  --from-file=krakend.json=infra/krakend.json \
  --dry-run=client -o yaml | kubectl apply -f -

kubectl apply -f infra/krakend.yaml
```

Последующие правки `infra/krakend.json` требуют обоих шагов заново: сначала обновить ConfigMap, затем перезапустить под (`kubectl rollout restart deploy/krakend`), иначе процесс шлюза останется со старым конфигом.

## Развёртывание микросервисов

Все три сервиса используют один и тот же чарт `infra/helm/microservice` и различаются только values-файлом. Имя релиза становится именем Service и Deployment, поэтому оно должно совпадать с хостами, на которые ссылается `infra/krakend.json` (`auth-service`, `order-service`, `delivery-service`).

```bash
helm upgrade --install auth-service     ./infra/helm/microservice -f ./infra/helm/values-auth.yaml
helm upgrade --install order-service    ./infra/helm/microservice -f ./infra/helm/values-order.yaml
helm upgrade --install delivery-service ./infra/helm/microservice -f ./infra/helm/values-delivery.yaml
```

## Доступ к веб-интерфейсам с localhost

Все сервисные типы в кластере — `ClusterIP`, наружу ничего не публикуется. Для доступа с рабочей станции используется `kubectl port-forward`. Каждую команду удобно запускать в отдельном терминале или фоне.

| Интерфейс | Локальный адрес | Учётные данные |
|---|---|---|
| API шлюза (KrakenD) | http://localhost:8080 | - |
| Graylog | http://localhost:9000 | admin / admin |
| Jaeger UI | http://localhost:16686 | - |
| Grafana | http://localhost:3000 | admin / admin |
| Prometheus | http://localhost:9090 | - |

Проброс портов:

```bash
# API-шлюз
kubectl port-forward deploy/krakend 8080:8080 &

# Graylog веб-интерфейс
kubectl port-forward svc/graylog 9000:9000 &

# Jaeger веб-интерфейс
kubectl port-forward svc/jaeger 16686:16686 &

# Grafana и Prometheus
kubectl port-forward svc/monitoring-grafana 3000:80 &
kubectl port-forward svc/monitoring-kube-prometheus-prometheus 9090:9090 &
```

Имена Service у Grafana и Prometheus зависят от имени релиза Helm (`monitoring` в примерах выше). Точные имена посмотрите так:

```bash
kubectl get svc
helm list
```

## Проверка работы

После проброса порта шлюза:

```bash
# регистрация пользователя
curl -s -X POST http://localhost:8080/api/auth/register \
  -H 'Content-Type: application/json' \
  -d '{"username":"user1","password":"pass1"}'

# вход, в ответе поле token
curl -s -X POST http://localhost:8080/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"user1","password":"pass1"}'

# создание заказа
curl -s -X POST http://localhost:8080/api/orders \
  -H "Authorization: Bearer <токен>" \
  -H 'Content-Type: application/json' \
  -d '{"item":"book","address":"Lenina 10"}'

# список заказов
curl -s http://localhost:8080/api/orders -H "Authorization: Bearer $TOKEN"

# список доставок (заполняется асинхронно после появления заказа)
curl -s http://localhost:8080/api/deliveries -H "Authorization: Bearer $TOKEN"
```

Токен создаётся как UUID строка, без использования криптографии, он выглядит не как обычный Bearer-токен, но ожидается он всё равно в Bearer
