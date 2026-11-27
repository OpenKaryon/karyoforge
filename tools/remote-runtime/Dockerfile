FROM debian@sha256:2c037a04925515fdd6ea85ea14a682d0e79931f5e9f5d07b6dbfc6ba12f9e858

LABEL org.openkaryon.karyoforge.fixture="remote"
ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get update \
    && apt-get install -y --no-install-recommends \
        openssh-server slurm-wlm munge python3 python3-venv r-base-core util-linux procps ca-certificates \
    && rm -rf /var/lib/apt/lists/* /etc/ssh/ssh_host_* \
    && useradd --create-home --shell /bin/bash fixture \
    && usermod --password '*' fixture

COPY slurm.conf cgroup.conf /etc/slurm/
COPY sshd_config /etc/ssh/sshd_config
COPY start.sh /usr/local/bin/karyoforge-remote-fixture
RUN chmod 0755 /usr/local/bin/karyoforge-remote-fixture
EXPOSE 22
WORKDIR /work
ENTRYPOINT ["/usr/local/bin/karyoforge-remote-fixture"]
