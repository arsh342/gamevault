import database, {
  FirebaseDatabaseTypes,
} from '@react-native-firebase/database';

// Database URL for the asia-southeast1 region
const DATABASE_URL =
  'https://tic-tac-toe---xo-game-default-rtdb.asia-southeast1.firebasedatabase.app';

// Database reference - using the native Firebase SDK
let db: FirebaseDatabaseTypes.Module | null = null;
let firebaseError: Error | null = null;

try {
  // The native Firebase SDK automatically reads config from google-services.json (Android)
  // and GoogleService-Info.plist (iOS)
  // Get database instance - it will use the URL from google-services.json
  db = database();
} catch (error) {
  console.warn('Firebase initialization failed:', error);
  firebaseError = error as Error;
}

export { db, firebaseError, DATABASE_URL };
