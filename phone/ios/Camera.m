#import "Words.h"
#import "Camera.h"
#import <AVFoundation/AVFoundation.h>
#import "BoxLink.h"

@interface Scanner : UIViewController <AVCaptureMetadataOutputObjectsDelegate>
@end
@implementation Scanner { AVCaptureSession *_session; AVCaptureVideoPreviewLayer *_preview; BOOL _done; }
- (void)viewDidLoad {
    [super viewDidLoad];
    self.view.backgroundColor = UIColor.blackColor;
    _session = [AVCaptureSession new];
    AVCaptureDevice *camera = [AVCaptureDevice defaultDeviceWithMediaType:AVMediaTypeVideo];
    AVCaptureDeviceInput *input = camera ? [AVCaptureDeviceInput deviceInputWithDevice:camera error:nil] : nil;
    AVCaptureMetadataOutput *codes = [AVCaptureMetadataOutput new];
    if (input && [_session canAddInput:input] && [_session canAddOutput:codes]) {
        [_session addInput:input];
        [_session addOutput:codes];
        [codes setMetadataObjectsDelegate:self queue:dispatch_get_main_queue()];
        codes.metadataObjectTypes = @[ AVMetadataObjectTypeQRCode ];
    }
    _preview = [AVCaptureVideoPreviewLayer layerWithSession:_session];
    _preview.videoGravity = AVLayerVideoGravityResizeAspectFill;
    [self.view.layer addSublayer:_preview];
    UILabel *say = [UILabel new];
    say.text = words(@"point_the_camera");
    say.textColor = UIColor.whiteColor;
    say.font = [UIFont fontWithName:@"HankenGrotesk-SemiBold" size:18] ?: [UIFont boldSystemFontOfSize:18];
    say.textAlignment = NSTextAlignmentCenter;
    say.numberOfLines = 0;
    UIButton *close = [UIButton systemButtonWithPrimaryAction:[UIAction actionWithTitle:words(@"cancel") image:nil identifier:nil handler:^(UIAction *a) {
        (void)a;
        [self dismissViewControllerAnimated:YES completion:nil];
    }]];
    close.tintColor = UIColor.whiteColor;
    close.titleLabel.font = say.font;
    UIStackView *stack = [[UIStackView alloc] initWithArrangedSubviews:@[ say, close ]];
    stack.axis = UILayoutConstraintAxisVertical;
    stack.spacing = 12;
    stack.translatesAutoresizingMaskIntoConstraints = NO;
    stack.layoutMargins = UIEdgeInsetsMake(16, 20, 16, 20);
    stack.layoutMarginsRelativeArrangement = YES;
    stack.backgroundColor = [UIColor colorWithRed:0.06 green:0.12 blue:0.15 alpha:0.86];
    stack.layer.cornerRadius = 14;
    [self.view addSubview:stack];
    [NSLayoutConstraint activateConstraints:@[
        [stack.centerXAnchor constraintEqualToAnchor:self.view.centerXAnchor],
        [stack.widthAnchor constraintLessThanOrEqualToAnchor:self.view.widthAnchor constant:-32],
        [stack.bottomAnchor constraintEqualToAnchor:self.view.safeAreaLayoutGuide.bottomAnchor constant:-24],
        [close.heightAnchor constraintGreaterThanOrEqualToConstant:44],
    ]];
    AVCaptureSession *s = _session;
    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{ [s startRunning]; });
}
- (void)viewDidLayoutSubviews {
    [super viewDidLayoutSubviews];
    _preview.frame = self.view.bounds;
}
- (void)viewDidDisappear:(BOOL)animated {
    [super viewDidDisappear:animated];
    AVCaptureSession *s = _session;
    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED, 0), ^{ [s stopRunning]; });
}
- (void)captureOutput:(AVCaptureOutput *)o didOutputMetadataObjects:(NSArray<AVMetadataObject *> *)found fromConnection:(AVCaptureConnection *)c {
    (void)o; (void)c;
    NSString *code = [found.firstObject isKindOfClass:AVMetadataMachineReadableCodeObject.class] ? ((AVMetadataMachineReadableCodeObject *)found.firstObject).stringValue : nil;
    if (_done || !code) return;
    _done = YES;
    [self dismissViewControllerAnimated:YES completion:^{ link_code(code); }];
}
@end

void scan_code(UIViewController *over) {
    [AVCaptureDevice requestAccessForMediaType:AVMediaTypeVideo completionHandler:^(BOOL allowed) {
        dispatch_async(dispatch_get_main_queue(), ^{
            if (!allowed) { link_no_camera(); return; }
            if (!over.presentedViewController) [over presentViewController:[Scanner new] animated:YES completion:nil];
        });
    }];
}
