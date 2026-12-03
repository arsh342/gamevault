import React, { useState } from 'react';
import { View, Text, Platform, NativeModules } from 'react-native';

// Use test ad unit ID for development, production ID for release
const adUnitId = __DEV__
  ? 'ca-app-pub-3940256099942544/6300978111' // Test banner ad unit ID
  : 'ca-app-pub-1944520057755652/6977249842'; // Your production ad unit ID

// Check if the native ads module is available (won't be in Expo Go)
const isAdsModuleAvailable = !!NativeModules.RNGoogleMobileAdsModule;

// Placeholder component for when ads aren't available
const AdPlaceholder = () => (
  <View
    style={{
      width: '100%',
      height: 50,
      alignSelf: 'center',
      justifyContent: 'center',
      alignItems: 'center',
    }}
  >
    {__DEV__ && (
      <Text style={{ fontSize: 12, color: '#888' }}>
        Ads require a development build
      </Text>
    )}
  </View>
);

// Only import the ads module if the native module is available
let BannerAd: any = null;
let BannerAdSize: any = null;

if (isAdsModuleAvailable) {
  try {
    const adsModule = require('react-native-google-mobile-ads');
    BannerAd = adsModule.BannerAd;
    BannerAdSize = adsModule.BannerAdSize;
  } catch {
    // Failed to load ads module
  }
}

const BannerAdComponent = () => {
  const [adError, setAdError] = useState(false);

  // If running in Expo Go, web, or ads module not available, show placeholder
  if (!isAdsModuleAvailable || Platform.OS === 'web' || adError || !BannerAd) {
    return <AdPlaceholder />;
  }

  return (
    <View
      style={{
        width: '100%',
        height: 50,
        alignSelf: 'center',
        justifyContent: 'center',
      }}
    >
      <BannerAd
        unitId={adUnitId}
        size={BannerAdSize.ANCHORED_ADAPTIVE_BANNER}
        onAdFailedToLoad={() => setAdError(true)}
      />
    </View>
  );
};

export default BannerAdComponent;
