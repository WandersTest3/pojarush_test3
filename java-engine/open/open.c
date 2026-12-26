/* `xdg-open`, which Minecraft runs to open a link or a folder on Linux: it tells the launcher,
 * which reads the named pipe POJARUSH_OPEN. */
#include <fcntl.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

int main(int argc, char **argv) {
    const char *pipe = getenv("POJARUSH_OPEN");
    if (argc < 2 || !pipe) return 2;
    int fd = open(pipe, O_WRONLY | O_NONBLOCK | O_CLOEXEC);
    if (fd < 0) return 3;
    char line[4096];
    size_t length = strlen(argv[1]);
    if (length > sizeof line - 2) length = sizeof line - 2;
    memcpy(line, argv[1], length);
    line[length] = '\n';
    int failed = write(fd, line, length + 1) != (ssize_t)(length + 1);
    close(fd);
    return failed ? 3 : 0;
}
