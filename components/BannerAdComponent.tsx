import React, { useRef } from 'react';
import { View } from 'react-native';
import {
  BannerAd,
  BannerAdSize,
  useForeground,
} from 'react-native-google-mobile-ads';

// Use test ad unit ID for development, production ID for release
const adUnitId = __DEV__
  ? 'ca-app-pub-3940256099942544/6300978111' // Test banner ad unit ID
  : 'ca-app-pub-1944520057755652/6977249842'; // Your production ad unit ID

const BannerAdComponent = () => {
  const bannerRef = useRef<BannerAd>(null);

  useForeground(() => {
    bannerRef.current?.load();
  });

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
        ref={bannerRef}
        unitId={adUnitId}
        size={BannerAdSize.ANCHORED_ADAPTIVE_BANNER}
      />
    </View>
  );
};

export default BannerAdComponent;
