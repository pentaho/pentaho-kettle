FROM golang@sha256:79390b5e5af9ee6e7b1173ee3eac7fadf6751a545297672916b59bfa0ecf6f71 AS build
WORKDIR /src
RUN --mount=type=cache,target=/go/pkg/mod --mount=type=cache,target=/root/.cache/go-build \
    git clone --depth 1 --branch RELEASE.2025-04-22T22-12-26Z https://github.com/minio/minio.git server \
    && test "$(git -C server rev-parse HEAD)" = 0d7408fc9969caf07de6a8c3a84f9fbb10a6739e \
    && cd server && GODEBUG=http2client=0 CGO_ENABLED=0 go build -o /out/minio .
WORKDIR /src
RUN --mount=type=cache,target=/go/pkg/mod --mount=type=cache,target=/root/.cache/go-build \
    git clone --depth 1 --branch RELEASE.2025-04-16T18-13-26Z https://github.com/minio/mc.git client \
    && test "$(git -C client rev-parse HEAD)" = b00526b153a31b36767991a4f5ce2cced435ee8e \
    && cd client && GODEBUG=http2client=0 CGO_ENABLED=0 go build -o /out/mc .
RUN mkdir -p /out/data /out/home

FROM scratch
COPY --from=build /out/minio /usr/local/bin/minio
COPY --from=build /out/mc /usr/local/bin/mc
COPY --from=build /etc/ssl/certs/ca-certificates.crt /etc/ssl/certs/ca-certificates.crt
COPY --from=build --chown=10001:10001 /out/data /data
COPY --from=build --chown=10001:10001 /out/home /home/minio
ENV HOME=/home/minio
USER 10001:10001