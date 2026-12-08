module.exports = {
  preset: '@react-native/jest-preset',
  setupFilesAfterEnv: ['<rootDir>/jest.setup.js'],
  // Jest's default (cores - 1) oversubscribes cold runs: each worker transforms React Native on its
  // own, in the first test of a suite, past the 5 s timeout. See docs/MOBILE_TEST_STRATEGY.md.
  maxWorkers: '25%',
  moduleNameMapper: {
    '\\.svg$': '<rootDir>/__mocks__/svgMock.js',
  },
  // Ship ESM from node_modules (e.g. @react-navigation/native); Jest must transform them.
  transformIgnorePatterns: [
    'node_modules/(?!((jest-)?react-native|@react-native(-community)?|@react-native-async-storage/async-storage|react-native-nitro-modules|react-native-nitro-image|react-native-vision-camera|react-native-vision-camera-barcode-scanner|react-native-vision-camera-worklets|react-native-worklets|@react-navigation|@react-navigation/.*|react-native-screens|react-native-safe-area-context|react-native-gesture-handler|@tanstack/.*)/)',
  ],
};
