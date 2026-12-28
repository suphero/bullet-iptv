#pragma once
#include <math.h>

/* Distance covered in dt_ms by a list let go at *velocity pt/s, slowing as UIScrollView's normal
   rate does (0.998 per ms). The exact integral, so the frame rate does not change where it stops. */
static inline double fling_step(double *velocity, double dt_ms) {
    const double keep = pow(0.998, dt_ms);
    const double moved = *velocity * (keep - 1) / (log(0.998) * 1000);
    *velocity *= keep;
    if (fabs(*velocity) < 10) *velocity = 0;
    return moved;
}

/* How far a page follows a finger that pulls it past its end: a third of the way at first, then less
   and less, never more than a third of the screen. */
static inline double stretch(double pull, double side) {
    return side <= 0 ? 0 : pull / 3 / (1 + fabs(pull) / side);
}
