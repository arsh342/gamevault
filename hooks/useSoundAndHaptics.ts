import { Platform } from 'react-native';
import * as Haptics from 'expo-haptics';
import { AudioPlayer, createAudioPlayer } from 'expo-audio';

// Sound files
const SOUNDS = {
  move: require('../assets/sounds/move.mp3'),
  victory: require('../assets/sounds/victory.mp3'),
  defeat: require('../assets/sounds/defeat.mp3'),
  draw: require('../assets/sounds/draw.mp3'),
} as const;

export type SoundType = keyof typeof SOUNDS;
export type HapticType =
  | 'light'
  | 'medium'
  | 'heavy'
  | 'success'
  | 'warning'
  | 'error'
  | 'selection';

// Audio players cache
const audioPlayers: Partial<Record<SoundType, AudioPlayer>> = {};

// Sound functions
export const playSound = async (
  soundType: SoundType,
  enabled: boolean = true,
): Promise<void> => {
  if (!enabled || Platform.OS === 'web') return;
  try {
    if (!audioPlayers[soundType]) {
      audioPlayers[soundType] = createAudioPlayer(SOUNDS[soundType]);
    }
    const player = audioPlayers[soundType]!;
    if (player.currentTime >= player.duration) {
      await player.seekTo(0);
    }
    player.play();
  } catch (error) {
    console.error('Error playing sound:', error);
  }
};

// Haptic functions
export const triggerHaptic = (type: HapticType = 'light'): void => {
  if (Platform.OS === 'web') return;

  try {
    switch (type) {
      case 'light':
        Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light);
        break;
      case 'medium':
        Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Medium);
        break;
      case 'heavy':
        Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Heavy);
        break;
      case 'success':
        Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success);
        break;
      case 'warning':
        Haptics.notificationAsync(Haptics.NotificationFeedbackType.Warning);
        break;
      case 'error':
        Haptics.notificationAsync(Haptics.NotificationFeedbackType.Error);
        break;
      case 'selection':
        Haptics.selectionAsync();
        break;
    }
  } catch (error) {
    console.error('Error triggering haptic:', error);
  }
};

// Combined game feedback functions
export const gameAudio = {
  // Play move sound with light haptic
  move: (soundEnabled: boolean = true) => {
    playSound('move', soundEnabled);
    triggerHaptic('light');
  },

  // Play victory sound with success haptic
  victory: (soundEnabled: boolean = true) => {
    playSound('victory', soundEnabled);
    triggerHaptic('success');
  },

  // Play defeat sound with error haptic
  defeat: (soundEnabled: boolean = true) => {
    playSound('defeat', soundEnabled);
    triggerHaptic('error');
  },

  // Play draw sound with warning haptic
  draw: (soundEnabled: boolean = true) => {
    playSound('draw', soundEnabled);
    triggerHaptic('warning');
  },

  // Just selection haptic (for UI interactions)
  select: () => {
    triggerHaptic('selection');
  },

  // Medium impact for important actions
  impact: () => {
    triggerHaptic('medium');
  },

  // Heavy impact for major events
  heavyImpact: () => {
    triggerHaptic('heavy');
  },
};

export default gameAudio;
