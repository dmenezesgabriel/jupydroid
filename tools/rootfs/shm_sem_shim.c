/*
 * Replaces musl's sem_open, whose publish step the platform refuses, with musl's own
 * algorithm over the syscall it permits.
 *
 * Android's SELinux policy denies link() to an app uid even between two files in its own
 * directory: measured on SM-X216B, link() between two files under the bound /dev/shm returns
 * EACCES while open, rename and unlink all succeed (proc_fd_shim.c measured the same denial
 * for apk-tools' linkat publish). musl's sem_open writes an initialized sem_t to
 * "/dev/shm/tmp-<nsec>", mmaps it, link()s that tmp onto "/dev/shm/<name>" and unlink()s the
 * tmp (musl src/thread/sem_open.c v1.2.5) - so every named semaphore, multiprocessing.Lock()
 * among them, died "Permission denied".
 *
 * Interposing link() cannot answer this: the shipped libc's sem_open reaches its own link()
 * by a direct call, not the PLT - readelf on the image's ld-musl lists no JUMP_SLOT for link -
 * so a preload's link() never sees it. sem_open itself IS called through the PLT by its
 * callers (_multiprocessing among them), so that is the symbol interposed, and this is musl's
 * algorithm verbatim except for the publish and minus the in-process semtab:
 *
 *   - publish: musl's link()+unlink(tmp) IS a move - the tmp exists only to be renamed. The
 *     app uid refuses link() but permits renameat2(AT_FDCWD, tmp, AT_FDCWD, name,
 *     RENAME_NOREPLACE), the same atomic create-or-EEXIST musl's retry loop reads (measured on
 *     the same device, same bind, same uid).
 *   - semtab: musl's is only a same-ino de-dup cache so two opens of one name share one
 *     mapping. Returning each open its own mapping keeps close-per-open balanced without it -
 *     and keeps this shim out of musl's sem_close, which walks that table unconditionally and
 *     would run off its end (or through its never-allocated NULL) on a pointer it never made.
 *     So sem_close is interposed with the munmap musl's falls through to.
 *
 * The name mapping is musl's __shm_mapname (src/mman/shm_open.c): leading '/'s stripped, one
 * component, no embedded '/', not "." or "..", else EINVAL/ENAMETOOLONG - the same rejections
 * callers already read.
 */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <pthread.h>
#include <semaphore.h>
#include <stdarg.h>
#include <stdio.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <time.h>
#include <unistd.h>

#ifndef RENAME_NOREPLACE
#define RENAME_NOREPLACE (1U << 0)
#endif

/* musl's FLAGS for the existing-name open, sem_open.c:44. */
#define SEM_OPEN_FLAGS (O_RDWR | O_NOFOLLOW | O_CLOEXEC | O_NONBLOCK)

static int publish(const char *tmp, const char *path) {
  return (int)syscall(SYS_renameat2, AT_FDCWD, tmp, AT_FDCWD, path, RENAME_NOREPLACE);
}

/* __shm_mapname's shape, musl src/mman/shm_open.c:9-26. Returns NULL with errno set on reject. */
static const char *shmPath(const char *name, char *buf) {
  while (*name == '/') name++;
  if (strchr(name, '/') != NULL || *name == 0 || (strlen(name) <= 2 && name[0] == '.' && name[strlen(name) - 1] == '.')) {
    errno = EINVAL;
    return NULL;
  }
  if (strlen(name) > NAME_MAX) {
    errno = ENAMETOOLONG;
    return NULL;
  }
  snprintf(buf, NAME_MAX + 10, "/dev/shm/%s", name);
  return buf;
}

sem_t *sem_open(const char *name, int flags, ...) {
  char path[NAME_MAX + 10], tmp[64];
  if (shmPath(name, path) == NULL) return SEM_FAILED;

  mode_t mode = 0;
  unsigned value = 0;
  flags &= O_CREAT | O_EXCL;
  if (flags & O_CREAT) {
    va_list ap;
    va_start(ap, flags);
    mode = va_arg(ap, mode_t) & 0666;
    value = va_arg(ap, unsigned);
    va_end(ap);
    if (value > SEM_VALUE_MAX) {
      errno = EINVAL;
      return SEM_FAILED;
    }
  }
  if (flags == (O_CREAT | O_EXCL) && access(path, F_OK) == 0) {
    errno = EEXIST;
    return SEM_FAILED;
  }

  int cs;
  pthread_setcancelstate(PTHREAD_CANCEL_DISABLE, &cs);
  void *map = MAP_FAILED;
  int e = 0;
  for (;;) {
    if (flags != (O_CREAT | O_EXCL)) {
      int fd = open(path, SEM_OPEN_FLAGS);
      if (fd >= 0) {
        map = mmap(0, sizeof(sem_t), PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
        close(fd);
        break;
      }
      if (errno != ENOENT) break;
    }
    if (!(flags & O_CREAT)) break;
    struct timespec ts;
    clock_gettime(CLOCK_REALTIME, &ts);
    snprintf(tmp, sizeof(tmp), "/dev/shm/tmp-%d-%d", (int)getpid(), (int)ts.tv_nsec);
    int fd = open(tmp, O_CREAT | O_EXCL | SEM_OPEN_FLAGS, mode);
    if (fd < 0) {
      if (errno == EEXIST) continue;
      break;
    }
    sem_t newsem;
    sem_init(&newsem, 1, value);
    if (write(fd, &newsem, sizeof newsem) != sizeof newsem ||
        (map = mmap(0, sizeof(sem_t), PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0)) == MAP_FAILED) {
      e = errno;
      close(fd);
      unlink(tmp);
      errno = e;
      break;
    }
    close(fd);
    if (publish(tmp, path) == 0) break;
    e = errno;
    unlink(tmp);
    munmap(map, sizeof(sem_t));
    map = MAP_FAILED;
    if (e != EEXIST || flags == (O_CREAT | O_EXCL)) {
      errno = e;
      break;
    }
  }
  pthread_setcancelstate(cs, 0);
  return map;
}

int sem_close(sem_t *sem) { return munmap(sem, sizeof *sem); }
