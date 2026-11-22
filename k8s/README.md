# Running SwiftDrop on Kubernetes (Minikube)

These manifests deploy the same images that `docker-compose` builds, into a
`swiftdrop` namespace on a local Minikube cluster.

## 1. Start the cluster

```powershell
minikube start --cpus=4 --memory=6144
minikube addons enable ingress
minikube addons enable metrics-server
```

`metrics-server` is what the HorizontalPodAutoscaler reads CPU from. Without it
the HPA shows `<unknown>` for the current utilisation.

## 2. Build the images inside Minikube

Minikube has its own Docker daemon. Build into it, and there is nothing to push
to a registry (this is why both Deployments use `imagePullPolicy: Never`).

```powershell
minikube docker-env | Invoke-Expression

cd Backend
docker build -t swiftdrop/backend:latest .

cd ..\Frontend
docker build -t swiftdrop/frontend:latest .
```

Check they are there:

```powershell
docker images | Select-String swiftdrop
```

## 3. Create the secret

```powershell
cd ..\Backend\k8s
Copy-Item 02-secret.example.yaml 02-secret.yaml
```

Open `02-secret.yaml` and fill in the real database, mail and AI values. The
file is git-ignored; only the example is committed.

## 4. Deploy

```powershell
kubectl apply -f 00-namespace.yaml
kubectl apply -f 01-configmap.yaml
kubectl apply -f 02-secret.yaml
kubectl apply -f 03-rabbitmq.yaml
kubectl apply -f 04-backend.yaml
kubectl apply -f 05-frontend.yaml
kubectl apply -f 06-ingress.yaml
kubectl apply -f 07-hpa.yaml
kubectl apply -f 08-networkpolicy.yaml
```

Or all at once, now that the secret exists:

```powershell
kubectl apply -f .
```

## 5. Check that it is up

```powershell
kubectl -n swiftdrop get pods -w
kubectl -n swiftdrop get svc,ingress,hpa
```

Every pod should reach `Running` with `READY 1/1`. The backend takes about a
minute on the first start, which is what the `startupProbe` allows for.

If a pod will not start:

```powershell
kubectl -n swiftdrop describe pod <pod name>
kubectl -n swiftdrop logs <pod name>
```

## 6. Open the application

```powershell
minikube ip
```

Add the printed address to `C:\Windows\System32\drivers\etc\hosts` (run Notepad
as administrator):

```
<minikube ip>  swiftdrop.local
```

Then open <http://swiftdrop.local>.

Quicker alternative without editing hosts:

```powershell
kubectl -n swiftdrop port-forward svc/frontend 8081:80
kubectl -n swiftdrop port-forward svc/backend 8080:8080
```

## 7. The two things worth demonstrating

**Self-healing.** Delete a backend pod and watch the Deployment replace it:

```powershell
kubectl -n swiftdrop get pods
kubectl -n swiftdrop delete pod <one backend pod>
kubectl -n swiftdrop get pods -w
```

The second replica keeps serving traffic while the first is recreated, so the
site stays up the whole time. Screenshot this.

**Scaling.**

```powershell
kubectl -n swiftdrop scale deployment backend --replicas=4
kubectl -n swiftdrop get pods
kubectl -n swiftdrop get hpa
```

## 8. Tear down

```powershell
kubectl delete namespace swiftdrop
minikube stop
```

## What is in each file

| File | Objects | Purpose |
| --- | --- | --- |
| `00-namespace.yaml` | Namespace | Keeps everything in `swiftdrop` |
| `01-configmap.yaml` | ConfigMap | Non-secret settings: profile, port, health probe groups, broker host |
| `02-secret.example.yaml` | Secret | Template for database, broker, mail and AI credentials |
| `03-rabbitmq.yaml` | Service, StatefulSet, PVC | Broker with persistent storage and a readiness check |
| `04-backend.yaml` | Service, Deployment | Two API replicas, startup/liveness/readiness probes, resource requests and limits |
| `05-frontend.yaml` | Service, Deployment | Nginx serving the React build |
| `06-ingress.yaml` | Ingress | `/` to the frontend, `/api` and `/actuator` to the backend |
| `07-hpa.yaml` | HorizontalPodAutoscaler | Scales the backend from 2 to 5 replicas on 70% CPU |
| `08-networkpolicy.yaml` | NetworkPolicy | Only the backend may reach RabbitMQ |

## Notes

- The database is the shared Neon instance, which lives outside the cluster, so
  there is no Postgres object here. The connection string comes from the Secret.
- The frontend image already proxies `/api` to the `backend` host, which
  resolves to the backend Service inside the namespace, so the same image works
  under `docker-compose` and under Kubernetes without changes.
- Flyway does not run on start-up, here or anywhere else. Migrations are applied
  deliberately with the migration script.
