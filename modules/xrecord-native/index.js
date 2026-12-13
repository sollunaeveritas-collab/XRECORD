const { NativeModules, NativeEventEmitter, Platform } = require("react-native");
const Native = NativeModules.XRecordNative;
const emitter = Native ? new NativeEventEmitter(Native) : null;

module.exports = {
  requestOverlayPermission: () => Native.requestOverlayPermission(),
  isOverlayAllowed: () => Native.isOverlayAllowed(),
  startMonitoring: () => Native.startMonitoring(),
  stopMonitoring: () => Native.stopMonitoring(),
  setTapPoint: (x, y) => Native.setTapPoint(x, y),
  setSensitivity: (value) => Native.setSensitivity(value),
  setColorSensorSettings: (enabled, triggerLimit, tolerance, referenceDelaySeconds, referenceChangeThreshold) => Native.setColorSensorSettings(enabled, triggerLimit, tolerance, referenceDelaySeconds, referenceChangeThreshold),
  setPanelSettings: (size, opacity, locked) => Native.setPanelSettings(size, opacity, locked),
  getSettings: () => Native.getSettings(),
  setDotSettings: (size, opacity, offsetX, offsetY) => Native.setDotSettings(size, opacity, offsetX, offsetY),
  setDotMode: (enabled) => Native.setDotMode(enabled),
  setTapDelay: (value) => Native.setTapDelay(value),
  openPointPicker: () => Native.openPointPicker(),
  openAccessibilitySettings: () => Native.openAccessibilitySettings(),
  isAccessibilityEnabled: () => Native.isAccessibilityEnabled(),
  addDetectionListener: (callback) => emitter
    ? emitter.addListener("XRecordDetection", callback)
    : { remove() {} },
  addPointSelectedListener: (callback) => emitter
    ? emitter.addListener("XRecordPointSelected", callback)
    : { remove() {} },
  isAvailable: Platform.OS === "android" && !!Native,
};
