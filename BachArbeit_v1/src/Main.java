import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.*;
import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.ColorConvertOp;
import java.awt.image.ConvolveOp;
import java.awt.image.Kernel;
import java.awt.image.BufferedImageOp;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Iterator;
import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.List;

public class Main {
    public static void main(String[] args) {
        // Batch process pictures from folder: add gray filter, save to another folder
        File inputDir;
        if (args != null && args.length > 0) {
            // If a path is provided as argument, use it as input directory
            inputDir = new File(args[0]);
        } else {
            inputDir = new File("picsrc");
        }

        // Output folder
        File outputDir = new File("picout");
        if (!outputDir.exists()) {
            boolean created = outputDir.mkdirs();
            if (!created) {
                System.err.println("Failed to create output directory: " + outputDir.getAbsolutePath());
                return;
            }
        }
        // Clear output directory contents at start
        File[] existing = outputDir.listFiles();
        if (existing != null) {
            for (File f : existing) {
                if (!deleteRecursively(f)) {
                    System.err.println("Warning: Could not delete: " + f.getAbsolutePath());
                }
            }
        }

        if (!inputDir.exists() || !inputDir.isDirectory()) {
            System.err.println("Input directory not found or not a directory: " + inputDir.getAbsolutePath());
            return;
        }

        // Ensure all available ImageIO plugins are loaded (helps in some environments)
        ImageIO.scanForPlugins();

        File[] files = inputDir.listFiles();
        if (files == null || files.length == 0) {
            System.err.println("No files found in input directory: " + inputDir.getAbsolutePath());
            return;
        }

        int processed = 0;
        int failed = 0;

        for (File inputFile : files) {
            if (inputFile.isDirectory()) continue; // skip subdirectories for simplicity

            try {
                BufferedImage inputImage = safeRead(inputFile);
                if (inputImage == null) {
                    System.err.println("Unsupported or unreadable image: " + inputFile.getAbsolutePath());
                    System.err.println("Supported reader formats: " + Arrays.toString(ImageIO.getReaderFormatNames()));
                    failed++;
                    continue;
                }

                // Convert to grayscale using ColorConvertOp
                ColorConvertOp op = new ColorConvertOp(ColorSpace.getInstance(ColorSpace.CS_GRAY), null);
                BufferedImage grayImage = new BufferedImage(inputImage.getWidth(), inputImage.getHeight(), BufferedImage.TYPE_BYTE_GRAY);
                op.filter(inputImage, grayImage);

                // Step 1: Find ear extreme points and create bounding square
                Rectangle earSquare = findEarBoundingSquare(grayImage);

                System.out.println("Ear bounding square: " + earSquare);

                // Step 2: Extract the ear region
                BufferedImage earRegion = grayImage.getSubimage(
                        earSquare.x,
                        earSquare.y,
                        earSquare.width,
                        earSquare.height
                );

                // Step 3: Find attachment points in the extracted region
                Point2D[] connectionPoints = findEarConnectionPoints(earRegion);

                // Adjust coordinates back to full image
                connectionPoints[0] = new Point2D.Double(
                        connectionPoints[0].getX() + earSquare.x,
                        connectionPoints[0].getY() + earSquare.y
                );
                connectionPoints[1] = new Point2D.Double(
                        connectionPoints[1].getX() + earSquare.x,
                        connectionPoints[1].getY() + earSquare.y
                );

                // Create output image with white background
                BufferedImage outputImage = new BufferedImage(
                        grayImage.getWidth(),
                        grayImage.getHeight(),
                        BufferedImage.TYPE_BYTE_GRAY);

                // Fill with white
                Graphics2D g2d = outputImage.createGraphics();
                g2d.setColor(Color.WHITE);
                g2d.fillRect(0, 0, outputImage.getWidth(), outputImage.getHeight());

                // Draw the ear region onto the white image
                g2d.drawImage(earRegion, earSquare.x, earSquare.y, null);

                // Draw X marks at connection points
                g2d.setColor(Color.RED);
                g2d.setStroke(new java.awt.BasicStroke(2));
                int xSize = 5;

                for (Point2D point : connectionPoints) {
                    if (point != null) {
                        int x = (int) point.getX();
                        int y = (int) point.getY();
                        g2d.drawLine(x - xSize, y - xSize, x + xSize, y + xSize);
                        g2d.drawLine(x - xSize, y + xSize, x + xSize, y - xSize);
                    }
                }

                // Draw line between the two attachment points
                if (connectionPoints[0] != null && connectionPoints[1] != null) {
                    g2d.setColor(Color.RED);
                    g2d.setStroke(new java.awt.BasicStroke(2));
                    g2d.drawLine(
                            (int) connectionPoints[0].getX(),
                            (int) connectionPoints[0].getY(),
                            (int) connectionPoints[1].getX(),
                            (int) connectionPoints[1].getY()
                    );
                }

                // Draw red border around the square
                g2d.setColor(Color.RED);
                g2d.setStroke(new java.awt.BasicStroke(2));
                g2d.drawRect(earSquare.x, earSquare.y, earSquare.width - 1, earSquare.height - 1);
                g2d.dispose();

                // Build output file name
                String baseName = stripExtension(inputFile.getName());
                File outputFile = new File(outputDir, baseName + "_gray.png");

                boolean ok = ImageIO.write(outputImage, "png", outputFile);
                if (!ok) {
                    System.err.println("No appropriate writer found for PNG format.");
                    failed++;
                    continue;
                }

                System.out.println("Grayscale image saved to: " + outputFile.getAbsolutePath());
                System.out.println("  Top attachment point: (" + (int)connectionPoints[0].getX() + ", " + (int)connectionPoints[0].getY() + ")");
                System.out.println("  Bottom attachment point: (" + (int)connectionPoints[1].getX() + ", " + (int)connectionPoints[1].getY() + ")");
                processed++;
            } catch (IOException e) {
                System.err.println("Error processing image: " + inputFile.getAbsolutePath() + " -> " + e.getMessage());
                failed++;
            }
        }

        System.out.println("Done. Processed: " + processed + ", Failed: " + failed + ". Input dir: " + inputDir.getAbsolutePath() + ", Output dir: " + outputDir.getAbsolutePath());
    }

    private static String stripExtension(String filename) {
        int idx = filename.lastIndexOf('.');
        return (idx == -1) ? filename : filename.substring(0, idx);
    }

    // Deletes files and directories recursively
    private static boolean deleteRecursively(File f) {
        if (f == null || !f.exists()) return true;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) {
                    if (!deleteRecursively(c)) {
                        return false;
                    }
                }
            }
        }
        return f.delete();
    }

    /**
     * Step 1: Find the ear's extreme points and create minimal bounding square
     */
    private static Rectangle findEarBoundingSquare(BufferedImage grayImage) {
        int width = grayImage.getWidth();
        int height = grayImage.getHeight();

        // Apply Gaussian blur to reduce noise
        float[] blurKernel = {
                1/16f, 2/16f, 1/16f,
                2/16f, 4/16f, 2/16f,
                1/16f, 2/16f, 1/16f
        };
        BufferedImageOp op = new ConvolveOp(new Kernel(3, 3, blurKernel));
        BufferedImage blurred = op.filter(grayImage, null);

        // Detect edges
        BufferedImage edges = detectEdges(blurred);

        // Search in the ENTIRE image
        int startX = 0;
        int endX = width;
        int startY = 0;
        int endY = height;

        int gridSize = 25;
        int gridWidth = (endX - startX) / gridSize;
        int gridHeight = (endY - startY) / gridSize;

        if (gridWidth == 0) gridWidth = 1;
        if (gridHeight == 0) gridHeight = 1;

        int[][] edgeDensity = new int[gridHeight][gridWidth];
        double[][] avgBrightness = new double[gridHeight][gridWidth];
        int[][] pixelCount = new int[gridHeight][gridWidth];

        int threshold = 50;

        // Calculate edge density AND average brightness for each grid cell
        for (int y = startY; y < endY; y++) {
            for (int x = startX; x < endX; x++) {
                int gray = getGrayValue(edges, x, y);
                int brightness = getGrayValue(grayImage, x, y);

                int gridY = (y - startY) / gridSize;
                int gridX = (x - startX) / gridSize;

                if (gridY >= 0 && gridY < gridHeight && gridX >= 0 && gridX < gridWidth) {
                    if (gray > threshold) {
                        edgeDensity[gridY][gridX]++;
                    }
                    avgBrightness[gridY][gridX] += brightness;
                    pixelCount[gridY][gridX]++;
                }
            }
        }

        // Calculate average brightness
        for (int gy = 0; gy < gridHeight; gy++) {
            for (int gx = 0; gx < gridWidth; gx++) {
                if (pixelCount[gy][gx] > 0) {
                    avgBrightness[gy][gx] /= pixelCount[gy][gx];
                }
            }
        }

        // Find region with moderate edge density AND skin-tone brightness
        int bestGridY = gridHeight / 2;
        int bestGridX = gridWidth / 2;
        double bestScore = -1;

        for (int gy = 0; gy < gridHeight; gy++) {
            for (int gx = 0; gx < gridWidth; gx++) {
                int density = edgeDensity[gy][gx];
                double brightness = avgBrightness[gy][gx];

                // More flexible scoring:
                // 1. Moderate edge density (lowered threshold from 10 to 5)
                // 2. Wider brightness range (60-220 instead of 80-200)
                if (density > 5 && brightness > 60 && brightness < 220) {
                    // Prefer moderate density (adjusted target from 50 to 40)
                    double densityScore = 1.0 / (1.0 + Math.abs(density - 40));
                    // Prefer mid-tone (around 130)
                    double brightnessScore = 1.0 / (1.0 + Math.abs(brightness - 130));
                    double totalScore = densityScore * 0.6 + brightnessScore * 0.4;

                    if (totalScore > bestScore) {
                        bestScore = totalScore;
                        bestGridY = gy;
                        bestGridX = gx;
                    }
                }
            }
        }

        // Convert back to image coordinates
        int centerX = startX + bestGridX * gridSize + gridSize / 2;
        int centerY = startY + bestGridY * gridSize + gridSize / 2;
        int searchRadius = gridSize * 3;

        List<Point> earEdgePoints = new ArrayList<>();

        for (int y = Math.max(0, centerY - searchRadius);
             y < Math.min(height, centerY + searchRadius); y++) {
            for (int x = Math.max(0, centerX - searchRadius);
                 x < Math.min(width, centerX + searchRadius); x++) {
                int gray = getGrayValue(edges, x, y);
                if (gray > threshold) {
                    earEdgePoints.add(new Point(x, y));
                }
            }
        }

        if (earEdgePoints.isEmpty()) {
            int size = searchRadius * 2;
            return new Rectangle(
                    Math.max(0, centerX - size/2),
                    Math.max(0, centerY - size/2),
                    Math.min(size, width),
                    Math.min(size, height)
            );
        }

        // Find extreme points (NORTH, EAST, SOUTH, WEST)
        int northY = Integer.MAX_VALUE;  // topmost
        int southY = Integer.MIN_VALUE;  // bottommost
        int westX = Integer.MAX_VALUE;   // leftmost
        int eastX = Integer.MIN_VALUE;   // rightmost

        Point northPoint = null;
        Point southPoint = null;
        Point westPoint = null;
        Point eastPoint = null;

        for (Point p : earEdgePoints) {
            if (p.y < northY) {
                northY = p.y;
                northPoint = p;
            }
            if (p.y > southY) {
                southY = p.y;
                southPoint = p;
            }
            if (p.x < westX) {
                westX = p.x;
                westPoint = p;
            }
            if (p.x > eastX) {
                eastX = p.x;
                eastPoint = p;
            }
        }

        // Calculate distances between extreme points
        int distanceEastWest = eastX - westX;
        int distanceNorthSouth = southY - northY;

        // Output extreme points to console
        System.out.println("=== Extreme Points of Ear ===");
        System.out.println("North (topmost):    " + (northPoint != null ? northPoint : "not found"));
        System.out.println("South (bottommost): " + (southPoint != null ? southPoint : "not found"));
        System.out.println("West (leftmost):    " + (westPoint != null ? westPoint : "not found"));
        System.out.println("East (rightmost):   " + (eastPoint != null ? eastPoint : "not found"));
        System.out.println("Distance East-West: " + distanceEastWest + " pixels");
        System.out.println("Distance North-South: " + distanceNorthSouth + " pixels");
        System.out.println("=============================");

        // Square size is the MAXIMUM of the two distances with GENEROUS padding
        // Increased padding from 25 to 50 to make square larger
        int padding = 50;
        int squareSize = Math.max(distanceEastWest, distanceNorthSouth) + (2 * padding);

        // Also apply a scaling factor to make the square even larger
        squareSize = (int)(squareSize * 1.3); // 30% larger

        // Center the square on the midpoint between extreme points
        int centerXFinal = (westX + eastX) / 2;
        int centerYFinal = (northY + southY) / 2;

        int squareX = centerXFinal - squareSize / 2;
        int squareY = centerYFinal - squareSize / 2;

        // Ensure square stays within image bounds
        squareX = Math.max(0, Math.min(squareX, width - squareSize));
        squareY = Math.max(0, Math.min(squareY, height - squareSize));

        // Adjust size if it exceeds image dimensions
        if (squareX + squareSize > width) squareSize = width - squareX;
        if (squareY + squareSize > height) squareSize = height - squareY;

        System.out.println("Final square size: " + squareSize + " pixels");
        System.out.println("Square position: (" + squareX + ", " + squareY + ")");

        return new Rectangle(squareX, squareY, squareSize, squareSize);
    }

    /**
     * Step 2: Find ear-head connection points in the extracted ear region
     */
    private static Point2D[] findEarConnectionPoints(BufferedImage earRegion) {
        Point2D[] points = new Point2D[2];

        int width = earRegion.getWidth();
        int height = earRegion.getHeight();

        // Apply edge detection to the ear region
        BufferedImage edges = detectEdges(earRegion);

        // Find all contour points
        List<Point> contourPoints = findContourPoints(edges);

        if (contourPoints.isEmpty()) {
            // Fallback
            points[0] = new Point2D.Double(0, 0);
            points[1] = new Point2D.Double(0, height - 1);
            return points;
        }

        // The ear-head connection is typically on the LEFT side of the ear region
        // Find the leftmost points
        int minX = Integer.MAX_VALUE;
        for (Point p : contourPoints) {
            if (p.x < minX) minX = p.x;
        }

        // Tolerance for finding points near the left edge
        int tolerance = width / 8;

        // Find topmost point near the left edge
        Point topPoint = null;
        int minY = Integer.MAX_VALUE;
        for (Point p : contourPoints) {
            if (p.x <= minX + tolerance && p.y < minY) {
                minY = p.y;
                topPoint = p;
            }
        }

        // Find bottommost point near the left edge
        Point bottomPoint = null;
        int maxY = Integer.MIN_VALUE;
        for (Point p : contourPoints) {
            if (p.x <= minX + tolerance && p.y > maxY) {
                maxY = p.y;
                bottomPoint = p;
            }
        }

        points[0] = new Point2D.Double(
                topPoint != null ? topPoint.x : 0,
                topPoint != null ? topPoint.y : 0
        );
        points[1] = new Point2D.Double(
                bottomPoint != null ? bottomPoint.x : 0,
                bottomPoint != null ? bottomPoint.y : height - 1
        );

        return points;
    }

    // Find all edge points that could be part of the ear contour
    private static List<Point> findContourPoints(BufferedImage edges) {
        List<Point> contourPoints = new ArrayList<>();
        int width = edges.getWidth();
        int height = edges.getHeight();
        int threshold = 80;

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int gray = getGrayValue(edges, x, y);
                if (gray > threshold) {
                    contourPoints.add(new Point(x, y));
                }
            }
        }

        return contourPoints;
    }

    // Applies Sobel edge detection
    private static BufferedImage detectEdges(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        BufferedImage edgeImage = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);

        int[][] sobelX = {{-1, 0, 1}, {-2, 0, 2}, {-1, 0, 1}};
        int[][] sobelY = {{-1, -2, -1}, {0, 0, 0}, {1, 2, 1}};

        for (int y = 1; y < height - 1; y++) {
            for (int x = 1; x < width - 1; x++) {
                int gx = 0, gy = 0;

                // Apply Sobel operators
                for (int i = -1; i <= 1; i++) {
                    for (int j = -1; j <= 1; j++) {
                        int pixel = new Color(image.getRGB(x + i, y + j)).getRed();
                        gx += sobelX[i + 1][j + 1] * pixel;
                        gy += sobelY[i + 1][j + 1] * pixel;
                    }
                }

                int magnitude = (int) Math.sqrt(gx * gx + gy * gy);
                magnitude = Math.min(255, Math.max(0, magnitude));

                int edgePixel = (magnitude << 16) | (magnitude << 8) | magnitude;
                edgeImage.setRGB(x, y, edgePixel);
            }
        }

        return edgeImage;
    }

    // Helper method to get grayscale value from an image
    private static int getGrayValue(BufferedImage img, int x, int y) {
        int rgb = img.getRGB(x, y);
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        return (r + g + b) / 3;
    }

    // Tries multiple strategies to read the image and returns null if not possible
    private static BufferedImage safeRead(File file) throws IOException {
        // First try the simple approach (File based)
        BufferedImage img = ImageIO.read(file);
        if (img != null) return img;

        IOException lastError = null;

        // Fallback 1: use ImageInputStream and stream-detected reader
        try (ImageInputStream iis = ImageIO.createImageInputStream(file)) {
            if (iis != null) {
                Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
                if (readers.hasNext()) {
                    ImageReader reader = readers.next();
                    try {
                        reader.setInput(iis, true, true);
                        BufferedImage bi = reader.read(0);
                        if (bi != null) return bi;
                    } catch (IOException e) {
                        lastError = e;
                    } finally {
                        reader.dispose();
                    }
                }
            }
        }

        String name = file.getName();
        String suffix = null;
        int dot = name.lastIndexOf('.');
        if (dot >= 0 && dot < name.length() - 1) {
            suffix = name.substring(dot + 1);
        }

        // Fallback 2: try readers by file suffix
        if (suffix != null) {
            Iterator<ImageReader> bySuffix = ImageIO.getImageReadersBySuffix(suffix);
            while (bySuffix.hasNext()) {
                ImageReader r = bySuffix.next();
                try (ImageInputStream iis2 = ImageIO.createImageInputStream(file)) {
                    r.setInput(iis2, true, true);
                    BufferedImage bi = r.read(0);
                    if (bi != null) return bi;
                } catch (IOException e) {
                    lastError = e;
                } finally {
                    r.dispose();
                }
            }
        }

        // Fallback 3: try readers by explicit format name "png" if extension suggests it
        if (suffix != null && suffix.equalsIgnoreCase("png")) {
            Iterator<ImageReader> byName = ImageIO.getImageReadersByFormatName("png");
            while (byName.hasNext()) {
                ImageReader r = byName.next();
                try (ImageInputStream iis2 = ImageIO.createImageInputStream(file)) {
                    r.setInput(iis2, true, true);
                    BufferedImage bi = r.read(0);
                    if (bi != null) return bi;
                } catch (IOException e) {
                    lastError = e;
                } finally {
                    r.dispose();
                }
            }
        }

        // Fallback 4: read into memory and try again
        try {
            byte[] bytes = java.nio.file.Files.readAllBytes(file.toPath());
            BufferedImage bi = ImageIO.read(new java.io.ByteArrayInputStream(bytes));
            if (bi != null) return bi;
        } catch (IOException e) {
            lastError = e;
        }

        if (lastError != null) {
            System.err.println("[DEBUG] Last error while reading image: " + lastError);
        }
        return null;
    }
}
