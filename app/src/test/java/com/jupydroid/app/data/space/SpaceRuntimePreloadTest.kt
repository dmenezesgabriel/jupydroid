package com.jupydroid.app.data.space

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/**
 * What the image's shims are given before anything runs: each preload by its path inside
 * the root, and the nameservers the getaddrinfo shim resolves against, including the
 * resolv.conf written for the gnu side.
 *
 * Split out of `SpaceRuntimeTest` once that file crossed the 500-line file-length gate.
 */
class SpaceRuntimePreloadTest : SpaceRuntimeFixture() {
  /**
   * Every Space process, not just the one being debugged. Android refuses some syscalls
   * with SECCOMP_RET_TRAP, and an unhandled SIGSYS terminates the process - which is the
   * only reason `import numpy` used to be fatal. The handler turns the
   * refusal back into the ENOSYS the kernel already returned. Setting it here rather than
   * per-launcher is what makes the server, the kernel and every future subprocess behave
   * the same; a Space where only some processes survive a refusal is the worst outcome.
   */
  @Test
  fun environment_preloadsTheSigsysHandlerByItsPathInsideTheRoot() {
    val preload = SpaceRuntime(spaceWithHandler(), nativeDir).environment().getValue("LD_PRELOAD")

    assertEquals("/lib/libsigsys_report.so", preload)
  }

  /**
   * The reports must go to a file, not stderr: ipykernel captures a kernel's stderr and
   * forwards it as cell output, so reporting there prints "SIGSYS seccomp-refused" into the
   * user's notebook on every numpy import. Measured on device before this was set.
   */
  @Test
  fun environment_sendsSigsysReportsToALogFileRatherThanTheUsersCellOutput() {
    val env = SpaceRuntime(spaceWithHandler(), nativeDir).environment()

    assertEquals("/tmp/sigsys.log", env["JUPYDROID_SIGSYS_LOG"])
  }

  /** A Space extracted before the handler existed must not get a preload pointing at nothing. */
  @Test
  fun environment_omitsThePreloadWhenTheHandlerIsNotInTheRootfs() {
    val empty = tempFolder.newFolder("space-without-handler")

    assertFalse(SpaceRuntime(empty, nativeDir).environment().containsKey("LD_PRELOAD"))
  }

  /**
   * **The x86_64 interposer joins the preload when the rootfs carries it**, and the arm64 rootfs
   * does not carry it - musl already issues the `*at` syscalls there, so it would be dead code
   * (`tools/rootfs/musl_at_shim.c`). One list rather than a per-ABI branch in Kotlin: the rootfs
   * that needs the shim is the rootfs that ships it.
   */
  @Test
  fun environment_preloadsTheAtShimBesideTheReporterWhenTheRootfsHasBoth() {
    val installed = spaceWithHandler().apply { File(this, "lib/libmusl_at_shim.so").writeText("ELF") }

    val preload = SpaceRuntime(installed, nativeDir).environment().getValue("LD_PRELOAD")

    assertEquals("/lib/libsigsys_report.so /lib/libmusl_at_shim.so", preload)
  }

  /** And a rootfs with the shim but no reporter still gets the shim: they are independent. */
  @Test
  fun environment_preloadsTheAtShimOnItsOwn() {
    val installed = spaceWith("lib/libmusl_at_shim.so")

    assertEquals("/lib/libmusl_at_shim.so", SpaceRuntime(installed, nativeDir).environment().getValue("LD_PRELOAD"))
  }

  /**
   * The proc-fd interposer joins the preload when the rootfs carries it, ahead of the at-shim:
   * both define access(), and preload order decides which definition callers resolve -
   * proc_fd's is the one that also answers /proc/self/fd (`tools/rootfs/proc_fd_shim.c`).
   */
  @Test
  fun environment_preloadsTheProcFdShimAheadOfTheAtShim() {
    val installed = spaceWith("lib/libproc_fd_shim.so").apply {
      File(this, "lib/libmusl_at_shim.so").writeText("ELF")
    }

    val preload = SpaceRuntime(installed, nativeDir).environment().getValue("LD_PRELOAD")

    assertEquals("/lib/libproc_fd_shim.so /lib/libmusl_at_shim.so", preload)
  }

  /**
   * The shm-sem interposer joins the preload where the image carries it: it is what
   * `sem_open`'s publish reaches for under Android's link() denial
   * (`tools/rootfs/shm_sem_shim.c`).
   */
  @Test
  fun environment_preloadsTheShmSemShimWhereTheImageCarriesIt() {
    val installed = spaceWith("lib/libshm_sem_shim.so")

    val preload = SpaceRuntime(installed, nativeDir).environment().getValue("LD_PRELOAD")

    assertEquals("/lib/libshm_sem_shim.so", preload)
  }

  /**
   * musl's own resolver cannot be redirected: this
   * joins the other two preloads exactly like they join each other, filtered by presence alone.
   */
  @Test
  fun environment_preloadsTheGetaddrinfoShimBesideTheOthersWhenTheRootfsHasIt() {
    val installed = spaceWithHandler().apply { File(this, "lib/libgetaddrinfo_shim.so").writeText("ELF") }

    val preload = SpaceRuntime(installed, nativeDir).environment().getValue("LD_PRELOAD")

    assertEquals("/lib/libsigsys_report.so /lib/libgetaddrinfo_shim.so", preload)
  }

  /**
   * The `jupydroid-proot` shim names its socket `jupydroid-proot-<id>` from this variable,
   * and the id is the Space directory's own name: [spaceDirIn] files a Space under `spaces/<id>`.
   */
  @Test
  fun environment_namesTheSpaceSoItsProotShimFindsItsService() {
    assertEquals("space-1", userSpaceRuntime.environment()["JUPYDROID_SPACE_ID"])
  }

  /** Sourced from Android's ConnectivityManager, bypassing /etc/resolv.conf entirely. */
  @Test
  fun environment_namesTheConfiguredNameserversWhenTheShimIsPresent() {
    val installed = spaceWith("lib/libgetaddrinfo_shim.so")
    val runtime = SpaceRuntime(installed, nativeDir, dnsServers = DnsServerSource { listOf("8.8.8.8", "1.1.1.1") })

    assertEquals("8.8.8.8,1.1.1.1", runtime.environment()["JUPYDROID_NAMESERVERS"])
  }

  /** No servers to report yet (e.g. no network observed since launch) - omitted, not blank. */
  @Test
  fun environment_omitsNameserversWhenNoneAreReported() {
    val installed = spaceWith("lib/libgetaddrinfo_shim.so")
    val runtime = SpaceRuntime(installed, nativeDir, dnsServers = DnsServerSource { emptyList() })

    assertFalse(runtime.environment().containsKey("JUPYDROID_NAMESERVERS"))
  }

  /** A Space extracted before the shim existed must not get nameservers a shim cannot use. */
  @Test
  fun environment_omitsNameserversWhenTheShimIsNotInTheRootfs() {
    val installed = tempFolder.newFolder("space-without-getaddrinfo-shim")
    val runtime = SpaceRuntime(installed, nativeDir, dnsServers = DnsServerSource { listOf("8.8.8.8") })

    assertFalse(runtime.environment().containsKey("JUPYDROID_NAMESERVERS"))
  }

  /**
   * glibc's resolver reads `etc/resolv.conf` where musl's cannot be redirected to it - the file
   * is rewritten on every server start so a network change reaches the next kernel, the same
   * freshness the nameserver snapshot gives musl's (ADR-0166).
   */
  @Test
  fun writeGnuResolvConf_namesTheConfiguredNameservers() {
    val spaceDir = tempFolder.newFolder("space")
    val runtime = SpaceRuntime(spaceDir, nativeDir, dnsServers = DnsServerSource { listOf("8.8.8.8", "1.1.1.1") })

    runtime.writeGnuResolvConf()

    assertEquals("nameserver 8.8.8.8\nnameserver 1.1.1.1\n", File(spaceDir, "etc/resolv.conf").readText())
  }

  /** No servers to report yet - there is nothing truer to write, so the file is left as it is. */
  @Test
  fun writeGnuResolvConf_leavesTheFileWhenNoServersAreReported() {
    val spaceDir = tempFolder.newFolder("space")
    val resolvConf = File(spaceDir, "etc/resolv.conf").apply {
      parentFile?.mkdirs()
      writeText("nameserver 192.0.2.1\n")
    }
    val runtime = SpaceRuntime(spaceDir, nativeDir, dnsServers = DnsServerSource { emptyList() })

    runtime.writeGnuResolvConf()

    assertEquals("nameserver 192.0.2.1\n", resolvConf.readText())
  }

  /** The image's entry may be a symlink; following it would write outside the Space's own file. */
  @Test
  fun writeGnuResolvConf_replacesASymlinkRatherThanFollowingIt() {
    val spaceDir = tempFolder.newFolder("space")
    val outside = tempFolder.newFile("outside.conf").apply { writeText("nameserver 192.0.2.9\n") }
    val resolvConf = File(spaceDir, "etc/resolv.conf")
    resolvConf.parentFile?.mkdirs()
    java.nio.file.Files.createSymbolicLink(resolvConf.toPath(), outside.toPath())
    val runtime = SpaceRuntime(spaceDir, nativeDir, dnsServers = DnsServerSource { listOf("8.8.8.8") })

    runtime.writeGnuResolvConf()

    assertFalse(java.nio.file.Files.isSymbolicLink(resolvConf.toPath()))
    assertEquals("nameserver 8.8.8.8\n", resolvConf.readText())
    assertEquals("nameserver 192.0.2.9\n", outside.readText())
  }
}
