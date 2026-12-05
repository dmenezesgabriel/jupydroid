/*
 * Turns a refused hard link into a copy, so glibc guests can publish files the way
 * their packages were written to.
 *
 * Android's SELinux policy denies link() and linkat() to an app uid even between two
 * files in its own directories: measured on SM-X216B, link() between filesDir files
 * returns EACCES while rename(2) and unlink(2) succeed. dpkg's status backup -
 * link("/var/lib/dpkg/status", "status-old") in dpkg's database.c - therefore dies
 * "Permission denied" mid-install, and so does every other package tool that reaches
 * a hard link. The musl image answers the same denial differently because apk-tools
 * gates its publish on access("/proc/self/fd") and takes the rename fallback when it
 * reports absent (tools/rootfs/proc_fd_shim.c); dpkg has no such probe - the link is
 * unconditional - so on glibc the call itself is what gets replaced.
 *
 * The substitute keeps link(2)'s contract where it can be observed: the destination
 * is created O_EXCL so an existing name is EEXIST like a real link, the source's
 * permission bits land on it, and content is copied byte for byte. What it cannot
 * keep is inode identity - the destination is a fresh inode, not the source's - but
 * every caller this exists for (dpkg's backups and file publishes) only needs the
 * bytes under the name.
 *
 * link() is the symbol dpkg calls; linkat() is what glibc's link() forwards and what
 * other tools (busybox ln, tar) reach directly, so both are interposed through the
 * same body.
 */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

static int (*real_linkat)(int olddirfd, const char *oldpath, int newdirfd, const char *newpath,
                          int flags);

/* Copies src's bytes to a freshly created dst at src's mode; errno of the failing step. */
static int link_by_copy(int src_fd, int dst_dirfd, const char *dst_path, mode_t mode) {
  char buffer[8192];
  int dst_fd = -1, result = -1;

  dst_fd = openat(dst_dirfd, dst_path, O_WRONLY | O_CREAT | O_EXCL, mode);
  if (dst_fd < 0) goto out;
  for (;;) {
    ssize_t got = read(src_fd, buffer, sizeof buffer);
    if (got < 0) goto out;
    if (got == 0) break;
    const char *cursor = buffer;
    while (got > 0) {
      ssize_t wrote = write(dst_fd, cursor, (size_t)got);
      if (wrote < 0) goto out;
      cursor += wrote;
      got -= wrote;
    }
  }
  result = 0;
out:
  /* Only a dst we created is ours to clean up - an EEXIST openat left someone else's. */
  if (result != 0 && dst_fd >= 0) unlinkat(dst_dirfd, dst_path, 0);
  if (dst_fd >= 0) close(dst_fd);
  return result;
}

int linkat(int olddirfd, const char *oldpath, int newdirfd, const char *newpath, int flags) {
  if (real_linkat == NULL) real_linkat = dlsym(RTLD_NEXT, "linkat");

  int rc = real_linkat(olddirfd, oldpath, newdirfd, newpath, flags);
  if (rc == 0 || (errno != EACCES && errno != EPERM)) return rc;

  /* Follow symlinks exactly as link(2) does: only when AT_SYMLINK_FOLLOW is set. */
  int src_fd = openat(olddirfd, oldpath,
                      O_RDONLY | O_CLOEXEC | ((flags & AT_SYMLINK_FOLLOW) ? 0 : O_NOFOLLOW));
  if (src_fd < 0) return -1;
  struct stat info;
  if (fstat(src_fd, &info) < 0) {
    int kept = errno;
    close(src_fd);
    errno = kept;
    return -1;
  }
  if (!S_ISREG(info.st_mode)) { /* link() on a non-file is EPERM. */
    close(src_fd);
    errno = EPERM;
    return -1;
  }
  int result = link_by_copy(src_fd, newdirfd, newpath, info.st_mode & 07777);
  close(src_fd);
  return result;
}

int link(const char *oldpath, const char *newpath) {
  return linkat(AT_FDCWD, oldpath, AT_FDCWD, newpath, 0);
}
