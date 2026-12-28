#include "measure.h"
#include <stdio.h>
static void say(const char *l) { puts(l); fflush(stdout); }
int main(int c, char **v) { if (c == 2) measure_start(v[1], say); else if (c == 3) measure(v[1], v[2], say); else return 2; return 0; }
