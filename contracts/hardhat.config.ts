import { HardhatUserConfig } from "hardhat/config";
import "@nomicfoundation/hardhat-toolbox";
import * as dotenv from "dotenv";

dotenv.config({ path: "../.env" });

const treasuryKey = process.env.TREASURY_PRIVATE_KEY || "";
const rpcUrl = process.env.CHAIN_RPC_URL || "https://polygon-amoy.drpc.org";

const config: HardhatUserConfig = {
    solidity: "0.8.20",
    networks: {
        amoy: {
            url: rpcUrl,
            chainId: 80002,
            accounts: treasuryKey ? [treasuryKey] : [],
            gasPrice: 35000000000, // 35 gwei minimum tip so Polygon Amoy confirms fast
        },
    },
};

export default config;