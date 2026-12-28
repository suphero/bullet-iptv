#pragma once
/* Measures the list core with a real list in `dir` and writes numbers only. */
void measure(const char *list, const char *dir, void (*say)(const char *line));
/* Then, in a new process: opens the folder `kept` that measure left. */
void measure_start(const char *kept, void (*say)(const char *line));
