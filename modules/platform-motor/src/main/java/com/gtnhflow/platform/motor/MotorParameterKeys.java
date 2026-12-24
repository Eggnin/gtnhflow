package com.gtnhflow.platform.motor;

/**
 * Canonical parameter keys exchanged via {@code ActionRequest.parameters()},
 * {@code ActionPermit.boundParameters()}, and {@code ControlLease.stopConditions()}.
 *
 * <p>Contains strictly generic platform execution parameters with zero business vocabulary.
 */
public final class MotorParameterKeys {

    public static final String PROTOCOL_TYPE = "protocolType";
    public static final String ADAPTER_ID = "adapterId";
    public static final String PROTOCOL_VERIFIED = "protocolVerified";
    public static final String S32_VERIFIED_CLICK_MODE = "s32VerifiedClickMode";

    public static final String EXPECTED_CONTAINER_TYPE = "expectedContainerType";
    public static final String OPERATION_DIRECTION = "operationDirection";
    public static final String SOURCE_SLOT = "sourceSlot";
    public static final String TARGET_SLOT = "targetSlot";
    public static final String CLICK_BUTTON = "clickButton";
    public static final String CLICK_MODE = "clickMode";

    public static final String EXPECTED_ITEM_REGISTRY = "expectedItemRegistry";
    public static final String EXPECTED_ITEM_META = "expectedItemMeta";
    public static final String EXPECTED_ITEM_NBT_HASH = "expectedItemNbtHash";
    public static final String EXPECTED_ITEM_NBT_PAYLOAD = "expectedItemNbtPayload";
    public static final String EXPECTED_DELTA_UNITS = "expectedDeltaUnits";

    public static final String EXPECTED_FLUID_REGISTRY = "expectedFluidRegistry";
    public static final String EXPECTED_FLUID_DELTA_MB = "expectedFluidDeltaMb";
    public static final String CARRIER_SLOT = "carrierSlot";
    public static final String CARRIER_COUNT = "carrierCount";
    public static final String EMPTY_REGISTRY = "emptyRegistry";
    public static final String EMPTY_META = "emptyMeta";
    public static final String EMPTY_TAG_HASH = "emptyTagHash";
    public static final String EMPTY_TAG_PAYLOAD = "emptyTagPayload";

    public static final String INTERACT_FACE = "interactFace";
    public static final String FORCE_SNEAK = "forceSneak";
    public static final String HOTBAR_SLOT = "hotbarSlot";

    public static final String RECEIPT_TIMEOUT_MS = "receiptTimeoutMs";
    public static final String RESYNC_TIMEOUT_MS = "resyncTimeoutMs";

    public static final String ALLOW_FLIGHT = "allowFlight";
    public static final String MAX_REACH = "maxReach";
    public static final String EXACT_DESTINATION = "exactDestination";
    public static final String REQUIRE_OPEN_LID = "requireOpenLid";

    public static final String DIR_WITHDRAW = "WITHDRAW";
    public static final String DIR_DEPOSIT = "DEPOSIT";
    public static final String DIR_PICKUP_TO_CURSOR = "PICKUP_TO_CURSOR";
    public static final String DIR_PICKUP_HALF = "PICKUP_HALF";
    public static final String DIR_RETURN_ONE = "RETURN_ONE_TO_SOURCE";
    public static final String DIR_RETURN_INPUT = "RETURN_ONE_TO_INPUT";
    public static final String DIR_PICKUP_CARRIER = "PICKUP_CARRIER";
    public static final String DIR_PICKUP_PLAYER = "PICKUP_PLAYER";
    public static final String DIR_PICKUP_FOR_SPLIT = "PICKUP_FOR_SPLIT";
    public static final String DIR_SPLIT_TO_PLAYER = "SPLIT_TO_PLAYER";
    public static final String DIR_PLACE_IN_SLOT = "PLACE_IN_SLOT";
    public static final String DIR_INSERT_CARRIER = "INSERT_CARRIER";
    public static final String DIR_PLACE_FROM_CURSOR = "PLACE_FROM_CURSOR";
    public static final String DIR_SHIFT_TRANSFER = "SHIFT_TRANSFER";
    public static final String DIR_DIRECT_EXTRACT = "DIRECT_EXTRACT";
    public static final String DIR_DIRECT_INSERT = "DIRECT_INSERT";

    private MotorParameterKeys() {}
}
