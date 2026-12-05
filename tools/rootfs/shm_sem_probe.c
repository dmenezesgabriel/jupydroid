/*
 * Build-stage proof that the preload's sem_open does the whole publish: create a named
 * semaphore, take it, reopen it by name, close both, unlink it. Run in the Dockerfile under
 * LD_PRELOAD so every call goes through shm_sem_shim.c - the create walks the
 * renameat2(NOREPLACE) publish, the reopen walks the existing-name open.
 */
#include <errno.h>
#include <fcntl.h>
#include <semaphore.h>
#include <stdio.h>

int main(void) {
  sem_unlink("/shm-sem-probe");
  sem_t *a = sem_open("/shm-sem-probe", O_CREAT | O_EXCL, 0600, 1);
  if (a == SEM_FAILED) {
    perror("sem_open create");
    return 1;
  }
  if (sem_wait(a) < 0) {
    perror("sem_wait");
    return 1;
  }
  sem_t *b = sem_open("/shm-sem-probe", 0);
  if (b == SEM_FAILED) {
    perror("sem_open existing");
    return 1;
  }
  if (sem_post(b) < 0 || sem_close(a) < 0 || sem_close(b) < 0) {
    perror("post/close");
    return 1;
  }
  if (sem_unlink("/shm-sem-probe") < 0) {
    perror("sem_unlink");
    return 1;
  }
  puts("SHIM-OK");
  return 0;
}
