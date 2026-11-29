package org.firetvcontroller.android;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;

final class Neon {
    static final int BLACK = 0xff080706, SURFACE = 0xff171411, MUTED = 0xffbbab9d;
    static final int ORANGE = 0xffff7a1a, AMBER = 0xffffa629, GOLD = 0xffffcf45, PEACH = 0xffffb779;
    static final int COPPER = 0xffb75928, WHITE = 0xfffff4ea, MINT = 0xff4bf5ac, RED = 0xffff6975;
    static final int POWER = 1, SETTINGS = 2, BACK = 3, HOME = 4, MENU = 5, KEYBOARD = 6;
    static final int UP = 7, RIGHT = 8, DOWN = 9, LEFT = 10;

    static int alpha(int color, int alpha) { return (color & 0xffffff) | (alpha << 24); }

    static int dp(Context context, float pixels) {
        return Math.round(pixels * context.getResources().getDisplayMetrics().density);
    }

    static Drawable capsule(Context context, int fill, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(context, 40));
        shape.setStroke(dp(context, 1), stroke);
        return shape;
    }

    static Drawable touch(Context context, int tint, Drawable background) {
        return new RippleDrawable(ColorStateList.valueOf(alpha(tint, 65)), background,
                capsule(context, Color.WHITE, Color.WHITE));
    }

    static Drawable round(Context context, int tint, float radius) {
        return new Round(tint, dp(context, radius), context.getResources().getDisplayMetrics().density);
    }

    static Drawable icon(Context context, int symbol, int tint, int size) {
        return new Drawable() {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path path = new Path();

            @Override public void draw(Canvas canvas) {
                drawIcon(canvas, paint, path, symbol, tint, getBounds().exactCenterX(),
                        getBounds().exactCenterY(), Math.min(getBounds().width(), getBounds().height()));
            }

            @Override public int getIntrinsicWidth() { return dp(context, size); }
            @Override public int getIntrinsicHeight() { return dp(context, size); }
            @Override public void setAlpha(int value) { }
            @Override public void setColorFilter(android.graphics.ColorFilter filter) { }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }

    static Button iconButton(Context context, int symbol, int tint, String label, int iconSize) {
        Button button = new Button(context) {
            Drawable glyph;

            @Override protected void onDraw(Canvas canvas) {
                if (glyph == null) glyph = icon(context, symbol, tint, iconSize);
                int size = glyph.getIntrinsicWidth();
                int left = (getWidth() - size) / 2;
                int top = (getHeight() - size) / 2;
                glyph.setBounds(left, top, left + size, top + size);
                glyph.draw(canvas);
            }
        };
        button.setContentDescription(label);
        button.setPadding(0, 0, 0, 0);
        button.setMinWidth(0);
        button.setMinHeight(0);
        button.setMinimumWidth(0);
        button.setMinimumHeight(0);
        button.setStateListAnimator(null);
        return button;
    }

    private static void drawIcon(Canvas canvas, Paint paint, Path path, int symbol, int tint,
                                 float centerX, float centerY, float size) {
        canvas.save();
        canvas.translate(centerX, centerY);
        canvas.scale(size / 24, size / 24);
        paint.setShader(null);
        paint.setColor(tint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.75f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        path.reset();
        switch (symbol) {
            case POWER:
                canvas.drawArc(-8, -7.5f, 8, 8.5f, -47, 274, false, paint);
                canvas.drawLine(0, -9.5f, 0, -1, paint);
                break;
            case SETTINGS:
                for (int i = 0; i < 32; i++) {
                    double angle = (i + 0.5) * Math.PI / 16;
                    float radius = i % 4 < 2 ? 9.2f : 7.4f;
                    float x = (float) Math.cos(angle) * radius;
                    float y = (float) Math.sin(angle) * radius;
                    if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
                }
                path.close();
                canvas.drawPath(path, paint);
                canvas.drawCircle(0, 0, 3.1f, paint);
                break;
            case BACK:
                path.moveTo(-2, -7);
                path.lineTo(-8, -1);
                path.lineTo(-2, 5);
                path.moveTo(-8, -1);
                path.lineTo(3, -1);
                path.cubicTo(7, -1, 9, 1, 9, 5.5f);
                canvas.drawPath(path, paint);
                break;
            case HOME:
                path.moveTo(-8, -1);
                path.lineTo(0, -8.5f);
                path.lineTo(8, -1);
                path.lineTo(8, 8);
                path.lineTo(2.5f, 8);
                path.lineTo(2.5f, 2.5f);
                path.lineTo(-2.5f, 2.5f);
                path.lineTo(-2.5f, 8);
                path.lineTo(-8, 8);
                path.close();
                canvas.drawPath(path, paint);
                break;
            case MENU:
                for (int y = -6; y <= 6; y += 6) canvas.drawLine(-8, y, 8, y, paint);
                break;
            case KEYBOARD:
                canvas.drawRoundRect(-10, -7, 10, 7, 2, 2, paint);
                for (int x = -6; x <= 6; x += 4) {
                    canvas.drawPoint(x, -2.8f, paint);
                    canvas.drawPoint(x, 0.5f, paint);
                }
                canvas.drawLine(-4, 4, 4, 4, paint);
                break;
            case UP: case RIGHT: case DOWN: case LEFT:
                canvas.rotate(90 * (symbol - UP));
                paint.setStrokeWidth(2.1f);
                path.moveTo(-6, 2.5f);
                path.lineTo(0, -3);
                path.lineTo(6, 2.5f);
                canvas.drawPath(path, paint);
                break;
            default:
                break;
        }
        canvas.restore();
    }

    private static final class Round extends Drawable {
        private final int tint;
        private final float radius;
        private final float density;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private Shader fill;
        private Shader edge;
        private Shader pressedEdge;
        private boolean pressed;

        Round(int tint, float radius, float density) {
            this.tint = tint;
            this.radius = radius;
            this.density = density;
        }

        @Override protected void onBoundsChange(android.graphics.Rect bounds) {
            rect.set(bounds);
            rect.inset(3 * density, 3 * density);
            fill = new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                    SURFACE, BLACK, Shader.TileMode.CLAMP);
            edge = new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                    alpha(tint, 190), alpha(tint, 74), Shader.TileMode.CLAMP);
            pressedEdge = new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                    tint, alpha(tint, 200), Shader.TileMode.CLAMP);
        }

        @Override public void draw(Canvas canvas) {
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            for (int i = 3; i > 0; i--) {
                paint.setStrokeWidth(density * (2 * i + 0.5f));
                paint.setColor(alpha(tint, (pressed ? 32 : 14) / i));
                canvas.drawRoundRect(rect, radius, radius, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.WHITE);
            paint.setShader(fill);
            canvas.drawRoundRect(rect, radius, radius, paint);
            if (pressed) {
                paint.setShader(null);
                paint.setColor(alpha(tint, 45));
                canvas.drawRoundRect(rect, radius, radius, paint);
            }
            paint.setColor(Color.WHITE);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(density * (pressed ? 1.8f : 1.15f));
            paint.setShader(pressed ? pressedEdge : edge);
            canvas.drawRoundRect(rect, radius, radius, paint);
        }

        @Override public boolean isStateful() { return true; }

        @Override protected boolean onStateChange(int[] states) {
            boolean active = false;
            for (int state : states) {
                if (state == android.R.attr.state_pressed || state == android.R.attr.state_focused
                        || state == android.R.attr.state_selected) active = true;
            }
            if (pressed == active) return false;
            pressed = active;
            invalidateSelf();
            return true;
        }

        @Override public void setAlpha(int value) { }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    static final class Pad extends ViewGroup {
        interface Action { void key(int key); }

        private final int[] keys = {RemoteSession.UP, RemoteSession.RIGHT, RemoteSession.DOWN, RemoteSession.LEFT, RemoteSession.OK};
        private final String[] labels = {"Arriba", "Derecha", "Abajo", "Izquierda", "Aceptar"};
        private final int[] colors = {GOLD, AMBER, ORANGE, PEACH};
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path[] sectors = {new Path(), new Path(), new Path(), new Path()};
        private final Action action;
        private float half;
        private float radius;
        private float inner;
        private Shader glow;
        private Shader ring;
        private Shader disc;
        private int selected = -1;
        private final Runnable repeat = new Runnable() {
            @Override public void run() {
                if (selected >= 0 && selected < 4 && isEnabled()) {
                    action.key(keys[selected]);
                    postDelayed(this, 105);
                }
            }
        };

        Pad(Context context, Action action) {
            super(context);
            this.action = action;
            setWillNotDraw(false);
            setClipChildren(false);
            setClipToPadding(false);
            for (int i = 0; i < keys.length; i++) {
                final int index = i;
                Button key = i == 4 ? new Button(context) : iconButton(context, UP + i, WHITE, labels[i], 29);
                key.setContentDescription(labels[i]);
                key.setBackground(null);
                key.setStateListAnimator(null);
                key.setPadding(0, 0, 0, 0);
                key.setOnClickListener(view -> action.key(keys[index]));
                key.setOnFocusChangeListener((view, focused) -> invalidate());
                if (i == 4) {
                    key.setText("OK");
                    key.setTextColor(WHITE);
                    key.setTextSize(25);
                    key.setTypeface(android.graphics.Typeface.create("sans-serif-medium", 0));
                    key.setBackground(round(context, ORANGE, 100));
                }
                addView(key);
            }
        }

        @Override public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            for (int i = 0; i < getChildCount(); i++) getChildAt(i).setEnabled(enabled);
            if (!enabled) clearTouch();
        }

        @Override protected void onMeasure(int width, int height) {
            int size = Math.min(MeasureSpec.getSize(width), MeasureSpec.getSize(height));
            setMeasuredDimension(size, size);
            for (int i = 0; i < getChildCount(); i++) {
                int side = (int) (size * (i == 4 ? .435f : .253f));
                int spec = MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY);
                getChildAt(i).measure(spec, spec);
            }
        }

        @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            for (int i = 0; i < getChildCount(); i++) {
                View button = getChildAt(i);
                double angle = (-90 + i * 90) * Math.PI / 180;
                float distance = i == 4 ? 0 : radius * .72f;
                int x = Math.round(half + (float) Math.cos(angle) * distance - button.getMeasuredWidth() / 2f);
                int y = Math.round(half + (float) Math.sin(angle) * distance - button.getMeasuredHeight() / 2f);
                button.layout(x, y, x + button.getMeasuredWidth(), y + button.getMeasuredHeight());
            }
        }

        @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            if (width == 0) return;
            half = width / 2f;
            radius = half - dp(getContext(), 9);
            inner = width * .435f / 2;
            glow = new RadialGradient(half, half, half, new int[]{0x00ff5310, 0x00ff5310, 0x45ff6720, 0x03ff5310},
                    new float[]{0, .75f, radius / half, 1}, Shader.TileMode.CLAMP);
            ring = new SweepGradient(half, half, new int[]{AMBER, ORANGE, COPPER, GOLD, AMBER}, null);
            disc = new RadialGradient(half, half, radius, SURFACE, BLACK, Shader.TileMode.CLAMP);
            RectF outer = new RectF(half - radius + 2, half - radius + 2, half + radius - 2, half + radius - 2);
            RectF inside = new RectF(half - inner, half - inner, half + inner, half + inner);
            for (int i = 0; i < sectors.length; i++) {
                float start = -133.5f + 90 * i;
                Path sector = sectors[i];
                sector.reset();
                sector.arcTo(outer, start, 87, true);
                sector.arcTo(inside, start + 87, -87, false);
                sector.close();
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            paint.setColor(Color.WHITE);
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(glow);
            canvas.drawCircle(half, half, half, paint);
            paint.setShader(disc);
            canvas.drawCircle(half, half, radius, paint);
            paint.setShader(null);
            for (int i = 0; i < sectors.length; i++) {
                boolean lit = selected == i || getChildAt(i).isFocused();
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(alpha(colors[i], lit ? 43 : 4));
                canvas.drawPath(sectors[i], paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(getContext(), 1));
                paint.setColor(alpha(colors[i], lit ? 155 : 28));
                canvas.drawPath(sectors[i], paint);
            }
            paint.setColor(Color.WHITE);
            paint.setShader(ring);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(getContext(), 1.6f));
            canvas.drawCircle(half, half, radius, paint);
            paint.setShader(null);
        }

        private int target(float x, float y) {
            float dx = x - half;
            float dy = y - half;
            double distance = Math.hypot(dx, dy);
            if (distance > half) return -1;
            if (distance <= inner) return 4;
            if (Math.abs(dx) > Math.abs(dy)) return dx > 0 ? 1 : 3;
            return dy > 0 ? 2 : 0;
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent event) {
            return event.getActionMasked() == MotionEvent.ACTION_DOWN
                    && isEnabled() && target(event.getX(), event.getY()) >= 0;
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    selected = target(event.getX(), event.getY());
                    if (!isEnabled() || selected < 0) return false;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    getChildAt(selected).setPressed(true);
                    if (selected < 4) {
                        getChildAt(selected).performClick();
                        postDelayed(repeat, 370);
                    }
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (selected >= 0 && selected != target(event.getX(), event.getY())) clearTouch();
                    return true;
                case MotionEvent.ACTION_UP:
                    if (selected == 4 && target(event.getX(), event.getY()) == 4) getChildAt(4).performClick();
                    clearTouch();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    clearTouch();
                    return true;
                default:
                    return true;
            }
        }

        private void clearTouch() {
            removeCallbacks(repeat);
            if (selected >= 0) getChildAt(selected).setPressed(false);
            selected = -1;
            invalidate();
        }

        @Override protected void onDetachedFromWindow() {
            clearTouch();
            super.onDetachedFromWindow();
        }
    }

    private Neon() { }
}
