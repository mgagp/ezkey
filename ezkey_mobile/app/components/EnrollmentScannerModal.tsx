/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Module: EnrollmentScannerModal
 * Description: React Native modal that scans enrollment QR codes via VisionCamera 5 (ML Kit on Android, AVFoundation on iOS).
 * Security Context: Aligns with docs/CRYPTO.md and docs/features/AUTH_SECURITY.md to preserve anti-enumeration guarantees
 *                   by limiting QR payload reuse and adhering to read-once token semantics.
 * @since 2025
 */

import React, {useCallback, useEffect, useMemo, useRef, useState} from 'react';
import {
  ActivityIndicator,
  Modal,
  Platform,
  StyleSheet,
  Text,
  TextInput,
  TouchableOpacity,
  View,
} from 'react-native';
import {Camera, useCameraDevice} from 'react-native-vision-camera';
import {useEnrollmentCodeOutput} from './enrollmentCodeOutput';
import {createThemedStyles, useTheme} from '../theme';

/**
 * Modal properties for the enrollment QR scanner.
 *
 * @since 2025
 */
type Props = {
  visible: boolean;
  onDismiss: () => void;
  onAmbiguous?: () => void;
  onScanned: (value: string) => void;
  /** Sheet title; defaults to the enrollment title. */
  title?: string;
  /** Cancel button label; defaults to "Cancel". */
  cancelLabel?: string;
  /**
   * Test seam only (#1892): a field to hand the scanner a QR text, for Maestro and the camera-less iOS
   * simulator. The caller passes it only behind the F2a gate (native debug build + flag + ack).
   */
  debugPaste?: {placeholder: string; actionLabel: string};
};

/**
 * Displays the secure enrollment scanner overlay responsible for capturing QR codes emitted by the Admin API.
 *
 * Uses {@link useEnrollmentCodeOutput}: ML Kit on Android, native AVFoundation on iOS.
 *
 * @param visible Whether the modal should be displayed.
 * @param onDismiss Callback invoked when the user cancels the modal.
 * @param onScanned Callback invoked with the decoded QR payload when a new value is detected.
 * @since 2025
 */
export const EnrollmentScannerModal: React.FC<Props> = ({
  visible,
  onDismiss,
  onScanned,
  onAmbiguous,
  title = 'Scan enrollment QR',
  cancelLabel = 'Cancel',
  debugPaste,
}) => {
  const {colors} = useTheme();
  const styles = useStyles();
  const [isActive, setIsActive] = useState(false);
  const [pastedText, setPastedText] = useState('');
  const lastScannedRef = useRef<string | undefined>(undefined);
  // VisionCamera 5.1+: resolve a concrete CameraDevice. Passing position string
  // ("back") to <Camera /> can throw while the device list is still empty.
  const device = useCameraDevice('back');

  useEffect(() => {
    setIsActive(visible);
    if (!visible) {
      lastScannedRef.current = undefined;
      setPastedText('');
    }
  }, [visible]);

  const handleScanned = useCallback(
    (value: string) => {
      if (lastScannedRef.current === value) {
        return;
      }
      lastScannedRef.current = value;
      setIsActive(false);
      onScanned(value);
    },
    [onScanned],
  );

  const barcodeOutput = useEnrollmentCodeOutput(handleScanned, onAmbiguous);

  const content = useMemo(() => {
    if (device == null) {
      return (
        <View style={styles.cameraPlaceholder}>
          <ActivityIndicator color={colors.textOnCamera} />
        </View>
      );
    }

    return (
      <Camera
        style={StyleSheet.absoluteFill}
        device={device}
        isActive={isActive}
        outputs={[barcodeOutput]}
      />
    );
  }, [barcodeOutput, colors.textOnCamera, device, isActive, styles.cameraPlaceholder]);

  return (
    <Modal visible={visible} animationType="slide" onRequestClose={onDismiss} transparent>
      <View style={styles.backdrop}>
        <View style={styles.sheet}>
          <Text style={styles.title}>{title}</Text>
          <View style={styles.cameraContainer}>{content}</View>
          {debugPaste ? (
            <View style={styles.debugPaste}>
              <TextInput
                testID="ezkey.e2e.scanner.debugPasteInput"
                value={pastedText}
                onChangeText={setPastedText}
                placeholder={debugPaste.placeholder}
                autoCapitalize="none"
                autoCorrect={false}
                // The debug scanner must preserve every byte, including the case of the raw URL.
                keyboardType={Platform.OS === 'android' ? 'visible-password' : 'default'}
                spellCheck={false}
                autoComplete="off"
                importantForAutofill="no"
                textContentType="none"
                returnKeyType="go"
                onSubmitEditing={() => {
                  if (pastedText.trim().length > 0) {
                    handleScanned(pastedText.trim());
                  }
                }}
                style={styles.debugPasteInput}
              />
              <TouchableOpacity
                testID="ezkey.e2e.scanner.debugPasteSubmit"
                onPress={() => handleScanned(pastedText.trim())}
                disabled={pastedText.trim().length === 0}
                style={styles.buttonSecondary}
                accessibilityRole="button">
                <Text style={styles.buttonSecondaryLabel}>{debugPaste.actionLabel}</Text>
              </TouchableOpacity>
            </View>
          ) : null}
          <View style={styles.actions}>
            <TouchableOpacity
              onPress={onDismiss}
              style={styles.buttonSecondary}
              accessibilityRole="button">
              <Text style={styles.buttonSecondaryLabel}>{cancelLabel}</Text>
            </TouchableOpacity>
          </View>
        </View>
      </View>
    </Modal>
  );
};

const useStyles = createThemedStyles(colors => ({
  backdrop: {
    flex: 1,
    backgroundColor: colors.overlay,
    justifyContent: 'center',
    padding: 16,
  },
  sheet: {
    backgroundColor: colors.background,
    borderRadius: 16,
    overflow: 'hidden',
    padding: 16,
    gap: 16,
  },
  title: {
    fontSize: 18,
    fontWeight: '600',
    color: colors.textPrimary,
    textAlign: 'center',
  },
  cameraContainer: {
    width: '100%',
    aspectRatio: 3 / 4,
    borderRadius: 12,
    overflow: 'hidden',
    backgroundColor: colors.cameraBackground,
  },
  cameraPlaceholder: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    backgroundColor: colors.cameraBackground,
  },
  debugPaste: {
    gap: 8,
  },
  debugPasteInput: {
    borderWidth: 1,
    borderColor: colors.borderContrast,
    borderRadius: 8,
    paddingHorizontal: 10,
    paddingVertical: 8,
    color: colors.textPrimary,
    fontSize: 12,
  },
  actions: {
    flexDirection: 'row',
    justifyContent: 'center',
    gap: 12,
  },
  buttonSecondary: {
    paddingVertical: 12,
    paddingHorizontal: 16,
    borderRadius: 12,
    borderWidth: 1,
    borderColor: colors.borderContrast,
  },
  buttonSecondaryLabel: {
    color: colors.textPrimary,
    fontSize: 14,
    fontWeight: '500',
  },
}));
