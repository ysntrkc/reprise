package com.reprise.symptom;

/** The closed set of body regions a symptom entry or issue may name. */
public enum BodyRegion {
  HEAD,
  NECK,
  SHOULDER_LEFT,
  SHOULDER_RIGHT,
  UPPER_ARM_LEFT,
  UPPER_ARM_RIGHT,
  ELBOW_LEFT,
  ELBOW_RIGHT,
  FOREARM_LEFT,
  FOREARM_RIGHT,
  WRIST_HAND_LEFT,
  WRIST_HAND_RIGHT,
  CHEST,
  ABDOMEN,
  UPPER_BACK,
  LOWER_BACK,
  HIP_LEFT,
  HIP_RIGHT,
  GLUTE_LEFT,
  GLUTE_RIGHT,
  THIGH_LEFT,
  THIGH_RIGHT,
  KNEE_LEFT,
  KNEE_RIGHT,
  CALF_LEFT,
  CALF_RIGHT,
  ANKLE_FOOT_LEFT,
  ANKLE_FOOT_RIGHT,
  OTHER;

  public static boolean isKnown(String value) {
    if (value == null) {
      return false;
    }
    try {
      BodyRegion.valueOf(value);
      return true;
    } catch (IllegalArgumentException ignored) {
      return false;
    }
  }
}
