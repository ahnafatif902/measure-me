"""Focused OpenCV checks for A4Detector's white-on-white candidate path.

These run the same CLAHE, Gaussian, Canny/adaptive/saturation, dilation,
contour, convex-hull and approxPolyDP parameters as A4Detector.kt. They do not
execute the Android Kotlin wrapper or MediaPipe.
"""
import unittest

import cv2
import numpy as np


WIDTH, HEIGHT = 960, 720
MIN_AREA = WIDTH * HEIGHT * 0.004


def detect_candidate(background_rgb):
    image = np.full((HEIGHT, WIDTH, 3), background_rgb, dtype=np.uint8)
    # A vertically held, pure white A4-like rectangle, fully inside the frame.
    image[130:590, 310:640] = (255, 255, 255)
    gray = cv2.cvtColor(image, cv2.COLOR_RGB2GRAY)
    enhanced = cv2.createCLAHE(clipLimit=2.5, tileGridSize=(8, 8)).apply(gray)
    enhanced = cv2.GaussianBlur(enhanced, (5, 5), 0)
    hsv = cv2.cvtColor(image, cv2.COLOR_RGB2HSV)
    saturation = hsv[:, :, 1]
    kernel = cv2.getStructuringElement(cv2.MORPH_RECT, (5, 5))
    masks = (
        (cv2.Canny(enhanced, 60, 180), cv2.RETR_LIST),
        (cv2.adaptiveThreshold(
            enhanced, 255, cv2.ADAPTIVE_THRESH_GAUSSIAN_C,
            cv2.THRESH_BINARY, 45, 5.0,
        ), cv2.RETR_EXTERNAL),
        (cv2.Canny(saturation, 20, 60), cv2.RETR_LIST),
    )
    candidates = []
    for mask, retrieval in masks:
        mask = cv2.dilate(mask, kernel)
        contours, _ = cv2.findContours(mask.copy(), retrieval, cv2.CHAIN_APPROX_SIMPLE)
        for contour in contours:
            area = abs(cv2.contourArea(contour))
            if area < MIN_AREA:
                continue
            x, y, width, height = cv2.boundingRect(contour)
            # Match A4Detector's image-edge false-positive rejection.
            if x <= 0 or y <= 0 or x + width >= WIDTH or y + height >= HEIGHT:
                continue
            hull = cv2.convexHull(contour)
            perimeter = cv2.arcLength(hull, True)
            if perimeter < 40:
                continue
            quad = cv2.approxPolyDP(hull, 0.04 * perimeter, True)
            if len(quad) != 4 or not cv2.isContourConvex(quad):
                continue
            rect_width, rect_height = cv2.minAreaRect(quad)[1]
            short_side, long_side = sorted((rect_width, rect_height))
            if long_side < 1e-3 or short_side / long_side < 0.15:
                continue
            candidates.append((abs(long_side / short_side - 1.41421356), area, quad))
    if not candidates:
        return None
    # Candidate ranking prefers the A4 ratio; area is a tie-breaker.
    return min(candidates, key=lambda candidate: (candidate[0], -candidate[1]))[2]


class WhiteOnWhiteDetectorTest(unittest.TestCase):
    def test_identical_pure_white_has_no_signal_and_is_not_detectable(self):
        # Mathematically there is no boundary in the pixels. CLAHE cannot
        # reconstruct an edge absent from every input channel.
        self.assertIsNone(detect_candidate((255, 255, 255)))

    def test_near_white_color_cast_is_found_by_the_saturation_path(self):
        quad = detect_candidate((255, 255, 230))
        self.assertIsNotNone(quad)
        self.assertEqual(4, len(quad))
        ratio = max(cv2.minAreaRect(quad)[1]) / min(cv2.minAreaRect(quad)[1])
        self.assertAlmostEqual(1.41421356, ratio, delta=0.08)

    def test_landscape_sheet_survives_hull_and_approximation(self):
        # Landscape projection: 297 px across by 210 px high. This exercises
        # the same convex-hull / approxPolyDP operations used in A4Detector.
        rectangle = np.array(
            [[[10, 10]], [[307, 10]], [[307, 220]], [[10, 220]]],
            dtype=np.int32,
        )
        hull = cv2.convexHull(rectangle)
        perimeter = cv2.arcLength(hull, True)
        quad = cv2.approxPolyDP(hull, 0.04 * perimeter, True)
        self.assertEqual(4, len(quad))
        self.assertTrue(cv2.isContourConvex(quad))
        rect_width, rect_height = cv2.minAreaRect(quad)[1]
        short_edge, long_edge = sorted((rect_width, rect_height))
        self.assertAlmostEqual(0.707, short_edge / long_edge, delta=0.002)
        self.assertAlmostEqual(160.0, 21.0 * 1600.0 / short_edge, delta=0.1)


if __name__ == "__main__":
    unittest.main(verbosity=2)
