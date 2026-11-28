# Local remote acceptance runtime

The remote test runner owns a Linux Docker container with OpenSSH, Python,
Python venv support, R and a real single-node Slurm scheduler. Its recipe uses
a SHA-256-pinned Debian base. Package versions are reported by the runtime
self-check and recorded in its local evidence; packages are installed only
inside the explicitly requested test image.

Install Docker, an OpenSSH client with ssh-keygen, Python for the controller,
and a JDK suitable for the pinned Gradle build. The runner uses OpenSSH from
PATH by default. OPENSSH_EXECUTABLE can select an absolute native client path
for the Make targets. The product does not provision this fixture when the
IDE or Remote tool window opens.

## Run the remote checks

**make test-remote** builds an owned image, starts a disposable container,
checks the actual scheduler and runs the native public remote suite. Its
SSH port is allocated only on **127.0.0.1**. Native checks cover saved host
profiles, literal SSH execution, native scientific run configurations,
Python/R probes, remote venv selection, Stop, lifecycle cancellation,
bounded control requests and environment editing.

The runner removes its newly created container when the command finishes,
including after a failing native test. It retains the image and local profile,
generated keys and evidence under the ignored
**.intellijPlatform/remote-fixture-tests** directory. It does not remove
unrelated containers or images.

For an offline Gradle invocation after resolving the pinned build dependencies:

~~~text
python tools/remote_fixture.py --action test --offline-gradle
~~~

Image preparation can still download the pinned base and Debian packages.
On Windows, native checks invoke the verified Gradle wrapper through Java
directly so characters in a profile path remain literal process arguments.

## Keep a fixture available

The persistent fixture uses **.intellijPlatform/remote-fixture**:

~~~text
make remote-runtime ACTION=build
make remote-runtime ACTION=start
make remote-runtime ACTION=status
make remote-runtime ACTION=smoke
make remote-runtime ACTION=stop
~~~

Build and start are explicit actions. Start requires an existing owned image;
rebuild requires stopping the existing container first. Status inspects local
fixture identity. Smoke sends explicit SSH and scheduler requests.

The printed **profile.json** path can be passed as **sshFixtureProfile** to
selected native Gradle tests. It records only the generated identity/trust
file paths, loopback endpoint and owned remote directory. A selected existing
fixture can also be used without removing it after the native checks:

~~~text
python tools/remote_fixture.py --action test --directory .intellijPlatform/remote-fixture --offline-gradle
~~~

A custom directory must be outside the checkout or below its ignored
**.intellijPlatform** directory. An existing unrecognized directory is
rejected. An OS file lock prevents overlapping management actions. Image and
container labels, immutable identities and the directory's owner ID must
match before cleanup; no broad name, user or image-based removal is used.

## Trust and scheduler checks

Each fixture has its own Ed25519 client identity. Unix key permissions or
the current Windows account's ACL protect the private file. The server gets
only the public key. Its separate known-hosts file is pinned from the public
key read through the verified owned Docker container. Self-checks verify
that a wrong pinned key is rejected. Normal user SSH keys, configuration and
trust files are retained.

The controller and worker run without SlurmDBD. Completed records remain in
the controller for an hour. The configuration uses individual consumable
CPUs so independent one-CPU jobs can run concurrently on its two-CPU node;
see the official [Slurm configuration reference](https://slurm.schedmd.com/slurm.conf.html).

The runtime self-check submits actual batch jobs and checks separate
stdout/stderr files, raw exit status for a command returning 7, and
cancellation of one selected job while another remains running. Unique
submission comments bind each status and cancellation request to that
self-check's job. Generated logs remain inside the owned container for
inspection until it is removed. This is an acceptance runtime with Linux
process tracking and no cgroup task/accounting plugin.

The owned SSH checks disable agent lookup and authenticate with their generated
identity. Native test processes inherit an isolated unused agent-socket path;
the parent environment and normal SSH-agent configuration remain unchanged.
