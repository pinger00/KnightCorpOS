/**
 * Canvas Renderer
 * Renders VideoFrame objects to a canvas with proper aspect ratio
 */
class CanvasRenderer {
    static MAX_BACKING_DIMENSION = 3840;
    static MAX_BACKING_PIXELS = 3840 * 2160;

    constructor(canvas) {
        this.canvas = canvas;
        this.ctx = canvas.getContext('2d');
        this.fitMode = 'contain';
        this.videoWidth = 0;
        this.videoHeight = 0;
        this.layoutCssWidth = 0;
        this.layoutCssHeight = 0;
        this.renderX = 0;
        this.renderY = 0;
        this.renderWidth = 0;
        this.renderHeight = 0;
        this.frameCount = 0;
        this.lastFpsTime = performance.now();
        this.currentFps = 0;
    }

    setFitMode(mode) {
        const nextMode = mode === 'cover' ? 'cover' : 'contain';
        if (this.fitMode === nextMode) return;
        this.fitMode = nextMode;
        if (this.videoWidth > 0 && this.videoHeight > 0) {
            this.updateLayout();
        }
    }

    /**
     * Render a VideoFrame to the canvas
     * @param {VideoFrame} frame
     */
    render(frame) {
        const sourceWidth = frame.displayWidth || frame.width;
        const sourceHeight = frame.displayHeight || frame.height;
        const backingSize = this.getBackingSize();

        if (sourceWidth !== this.videoWidth || sourceHeight !== this.videoHeight) {
            this.videoWidth = sourceWidth;
            this.videoHeight = sourceHeight;
            this.updateLayout();
        } else if (this.canvas.width !== backingSize.width || this.canvas.height !== backingSize.height ||
            this.layoutCssWidth !== this.canvas.clientWidth || this.layoutCssHeight !== this.canvas.clientHeight) {
            this.updateLayout();
        }

        this.ctx.drawImage(frame, this.renderX, this.renderY, this.renderWidth, this.renderHeight);
        if (typeof frame.close === 'function') {
            frame.close();
        }

        this.frameCount++;
        this.updateFps();
    }

    updateLayout() {
        // Use the canvas element's own CSS size, not the parent container.
        // When the ad banner is visible, the canvas is shorter than the container
        // due to flex layout — using container size would cause touch Y offset.
        const canvasWidth = Math.max(1, this.canvas.clientWidth);
        const canvasHeight = Math.max(1, this.canvas.clientHeight);
        const backingSize = this.getBackingSize(canvasWidth, canvasHeight);
        this.layoutCssWidth = canvasWidth;
        this.layoutCssHeight = canvasHeight;

        this.canvas.width = backingSize.width;
        this.canvas.height = backingSize.height;

        const backingWidth = this.canvas.width;
        const backingHeight = this.canvas.height;

        // Calculate aspect-ratio-correct rendering area (letterbox/pillarbox)
        const videoAspect = this.videoWidth / this.videoHeight;
        const canvasAspect = backingWidth / backingHeight;

        if (this.fitMode === 'cover') {
            if (videoAspect > canvasAspect) {
                this.renderHeight = backingHeight;
                this.renderWidth = backingHeight * videoAspect;
                this.renderX = (backingWidth - this.renderWidth) / 2;
                this.renderY = 0;
            } else {
                this.renderWidth = backingWidth;
                this.renderHeight = backingWidth / videoAspect;
                this.renderX = 0;
                this.renderY = (backingHeight - this.renderHeight) / 2;
            }
        } else if (videoAspect > canvasAspect) {
            // Video is wider — letterbox (black bars top/bottom)
            this.renderWidth = backingWidth;
            this.renderHeight = backingWidth / videoAspect;
            this.renderX = 0;
            this.renderY = (backingHeight - this.renderHeight) / 2;
        } else {
            // Video is taller — pillarbox (black bars left/right)
            this.renderHeight = backingHeight;
            this.renderWidth = backingHeight * videoAspect;
            this.renderX = (backingWidth - this.renderWidth) / 2;
            this.renderY = 0;
        }

        // Clear canvas (for letterbox/pillarbox bars)
        this.ctx.fillStyle = '#000';
        this.ctx.fillRect(0, 0, backingWidth, backingHeight);
    }

    getBackingSize(cssWidth = this.canvas.clientWidth, cssHeight = this.canvas.clientHeight) {
        const width = Math.max(1, cssWidth);
        const height = Math.max(1, cssHeight);
        const dpr = Math.max(1, (typeof window !== 'undefined' && window.devicePixelRatio) || 1);
        const pixelBudgetScale = Math.sqrt(CanvasRenderer.MAX_BACKING_PIXELS / (width * height));
        const scale = Math.min(
            dpr,
            CanvasRenderer.MAX_BACKING_DIMENSION / width,
            CanvasRenderer.MAX_BACKING_DIMENSION / height,
            pixelBudgetScale
        );
        return {
            width: Math.max(1, Math.round(width * scale)),
            height: Math.max(1, Math.round(height * scale))
        };
    }

    /**
     * Convert canvas coordinates to normalized video coordinates (0-1)
     */
    canvasToVideo(canvasX, canvasY) {
        // Pointer events use CSS pixels while drawImage geometry uses the
        // high-DPI backing store. Convert through the actual displayed rect so
        // touch mapping remains correct at every browser DPR and viewport size.
        const rect = this.canvas.getBoundingClientRect();
        const backingX = canvasX * this.canvas.width / Math.max(1, rect.width);
        const backingY = canvasY * this.canvas.height / Math.max(1, rect.height);
        const x = (backingX - this.renderX) / this.renderWidth;
        const y = (backingY - this.renderY) / this.renderHeight;
        return {
            x: Math.max(0, Math.min(1, x)),
            y: Math.max(0, Math.min(1, y)),
            inBounds: x >= 0 && x <= 1 && y >= 0 && y <= 1
        };
    }

    updateFps() {
        const now = performance.now();
        if (now - this.lastFpsTime >= 1000) {
            this.currentFps = this.frameCount;
            this.frameCount = 0;
            this.lastFpsTime = now;
        }
    }

    getFps() {
        return this.currentFps;
    }

    destroy() {
        this.ctx = null;
    }
}
