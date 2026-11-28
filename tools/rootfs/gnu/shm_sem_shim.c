/*
 * Replaces glibc's sem_open, whose publish step the platform refuses, with glibc's own
 * algorithm over the syscall it permits - the gnu payload's twin of ../shm_sem_shim.c.
 *
 * Android's SELinux policy denies link() to an app uid even between two files in its own
 * directory: measured on SM-X216B under the payload's Debian trixie glibc 2.41, shm_open
 * creates and lists fine over the bound /dev/shm while sem_open returns EACCES - glibc's
 * sem_open writes an initialized sem_t to "/dev/shm/sem.XXXXXX", mmaps it, __link()s that
 * tmp onto "/dev/shm/sem.<name>" and unlink()s the tmp (glibc sysdeps/pthread/sem_open.c).
 *
 * Interposing link() cannot answer this: __link is a libc-internal (libc_hidden) call, not
 * PLT-reachable - so a preload's link() never sees it. sem_open itself IS called through
 * the PLT by its callers (_multiprocessing among them), so that is the symbol interposed,
 * and this is glibc's algorithm verbatim except for the publish and minus the search tree:
 *
 *   - publish: glibc's __link()+unlink(tmp) IS a move - the tmp exists only to be renamed.
 *     The app uid refuses link() but permits renameat2(AT_FDCWD, tmp, AT_FDCWD, name,
 *     RENAME_NOREPLACE), the same atomic create-or-EEXIST glibc's try_again loop reads
 *     (measured on the same device, same bind, same uid).
 *   - search tree: glibc's __sem_check_add_mapping keeps a same-name dedup so two opens of
 *     one name share one mapping. Returning each open its own mapping keeps close-per-open
 *     balanced without it - and keeps this shim out of glibc's sem_close, whose
 *     __sem_remove_mapping fails EINVAL on a mapping the tree never saw. So sem_close is
 *     interposed with the munmap every mapping here answers.
 *   - futex_supports_pshared is glibc's probe for kernels too old for process-shared
 *     futexes; sem_wait on the mapping below exercises the same primitive, so the check
 *     adds nothing here.
 *
 * The name mapping is __shm_get_name's (posix/shm-directory.c): leading '/'s stripped, one
 * component under "/dev/shm/sem.", no embedded '/', else EINVAL/ENAMETOOLONG - the same
 * rejections callers already read. shm_open, shm_unlink and sem_unlink are plain file ops
 * over the bound dir and need no interposing (measured above).
 */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <pthread.h>
#include <semaphore.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

#ifndef RENAME_NOREPLACE
#define RENAME_NOREPLACE (1U << 0)
#endif

/* glibc's SEM_OPEN_FLAGS for the existing-name open, sem_open.c:35. */
#define SEM_OPEN_FLAGS (O_RDWR | O_NOFOLLOW | O_CLOEXEC)

/* sizeof (SHMDIR) + 4 + NAME_MAX - shm-directory.h's shmdir_name, "sem." in the +4. */
#define SEM_PATH_MAX (sizeof "/dev/shm/" + 4 + NAME_MAX)

/* glibc's tmp-file retry bound, sem_open.c:124. */
#define NRETRIES 50

static int publish(const char *tmp, const char *path) {
  return (int)syscall(SYS_renameat2, AT_FDCWD, tmp, AT_FDCWD, path, RENAME_NOREPLACE);
}

/* __shm_get_name's shape, posix/shm-directory.c:28-62, sem_prefix always true. */
static int shmName(const char *name, char *buf) {
  while (*name == '/') name++;
  size_t namelen = strlen(name);
  if (namelen == 0 || strchr(name, '/') != NULL) return EINVAL;
  snprintf(buf, SEM_PATH_MAX, "/dev/shm/sem.%s", name);
  if (namelen > NAME_MAX) return ENAMETOOLONG;
  if (strlen(buf) >= SEM_PATH_MAX) return EINVAL;
  return 0;
}

sem_t *sem_open(const char *name, int oflag, ...) {
  char shm_name[SEM_PATH_MAX];
  int err = shmName(name, shm_name);
  if (err != 0) {
    errno = err;
    return SEM_FAILED;
  }

  int state;
  pthread_setcancelstate(PTHREAD_CANCEL_DISABLE, &state);
  sem_t *result = SEM_FAILED;
  int fd = -1;

  /* glibc's shape verbatim: !(O_CREAT && O_EXCL) opens first, else straight to try_create. */
  if ((oflag & O_CREAT) == 0 || (oflag & O_EXCL) == 0) {
try_again:
    fd = open(shm_name, (oflag & O_EXCL) | SEM_OPEN_FLAGS);
    if (fd == -1) {
      if ((oflag & O_CREAT) != 0 && errno == ENOENT) goto try_create;
      goto out;
    }
    result = mmap(NULL, sizeof(sem_t), PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    goto out;
  }

  {
  try_create: {
    va_list ap;
    va_start(ap, oflag);
    mode_t mode = va_arg(ap, mode_t);
    unsigned value = va_arg(ap, unsigned);
    va_end(ap);
    if (value > SEM_VALUE_MAX) {
      errno = EINVAL;
      goto out;
    }

    sem_t initsem;
    if (sem_init(&initsem, 1, value) != 0) goto out;

    char tmpfname[] = "/dev/shm/sem.XXXXXX";
    int retries = 0;
    for (;;) {
      if (mktemp(tmpfname) == NULL) goto out;
      fd = open(tmpfname, O_CREAT | O_EXCL | SEM_OPEN_FLAGS, mode);
      if (fd >= 0) break;
      if (errno != EEXIST || ++retries >= NRETRIES) {
        if (errno == EEXIST) errno = EAGAIN;
        goto out;
      }
      memcpy(tmpfname + sizeof(tmpfname) - 7, "XXXXXX", 6);
    }

    if (write(fd, &initsem, sizeof initsem) != sizeof initsem ||
        (result = mmap(NULL, sizeof(sem_t), PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0)) == MAP_FAILED) {
      unlink(tmpfname);
      goto out;
    }
    if (publish(tmpfname, shm_name) != 0) {
      int e = errno;
      munmap(result, sizeof(sem_t));
      result = SEM_FAILED;
      unlink(tmpfname);
      if ((oflag & O_EXCL) == 0 && e == EEXIST) {
        close(fd);
        fd = -1;
        goto try_again;
      }
      errno = e;
      goto out;
    }
    /* The rename consumed the tmp: glibc's trailing unlink is a no-op here. */
  }
  }

out:
  if (fd != -1) {
    int save = errno;
    close(fd);
    errno = save;
  }
  if (result == MAP_FAILED) result = SEM_FAILED;
  pthread_setcancelstate(state, NULL);
  return result;
}

int sem_close(sem_t *sem) { return munmap(sem, sizeof *sem); }
