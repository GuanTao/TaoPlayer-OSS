//
// Copyright 2026 Yantao Digital Intelligence Inc
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//      http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.
//

import CarPlay
import TaoShared
import UIKit

/// The car screen. The templates are built in Kotlin (`TaoCarPlay` in apps/ios-shared); this class
/// only exists because the scene manifest needs an Objective-C class name.
final class CarPlaySceneDelegate: UIResponder, CPTemplateApplicationSceneDelegate {
    private var carPlay: TaoCarPlay?

    func templateApplicationScene(
        _ templateApplicationScene: CPTemplateApplicationScene,
        didConnect interfaceController: CPInterfaceController
    ) {
        let carPlay = TaoCarPlay(interfaceController: interfaceController)
        carPlay.connect()
        self.carPlay = carPlay
    }

    func templateApplicationScene(
        _ templateApplicationScene: CPTemplateApplicationScene,
        didDisconnectInterfaceController interfaceController: CPInterfaceController
    ) {
        carPlay?.disconnect()
        carPlay = nil
    }
}
